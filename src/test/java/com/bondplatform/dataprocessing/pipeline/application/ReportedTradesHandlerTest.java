package com.bondplatform.dataprocessing.pipeline.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.canonical.application.CanonicalFile;
import com.bondplatform.dataprocessing.canonical.application.CanonicalFileStore;
import com.bondplatform.dataprocessing.canonical.application.RejectedRecordStore;
import com.bondplatform.dataprocessing.canonical.domain.BhavcopyContract;
import com.bondplatform.dataprocessing.canonical.domain.CanonicalRow;
import com.bondplatform.dataprocessing.canonical.domain.IcdmContract;
import com.bondplatform.dataprocessing.contract.application.PinnedContracts;
import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.job.application.PermanentFailureException;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.job.domain.ManifestLocation;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest.PinnedContractVersions;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredJob;
import com.bondplatform.dataprocessing.publication.application.PublishReportedTrades;
import com.bondplatform.dataprocessing.publication.application.PublishedReportedTrades;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts.Decision;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.source.application.LoadManifest;
import com.bondplatform.dataprocessing.source.application.SourceObjectReader;
import com.bondplatform.dataprocessing.source.domain.Manifest;
import com.bondplatform.dataprocessing.source.domain.ManifestFile;
import com.bondplatform.dataprocessing.source.domain.SourceFormat;
import com.bondplatform.dataprocessing.source.domain.SourceRead;
import com.bondplatform.dataprocessing.source.domain.VerifiedSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/** The reported-trades handler (LLD section 26.1) and its log line (U-YLD-25, LLD 26.8). */
class ReportedTradesHandlerTest {

  private static final PinnedContracts CONTRACTS = IcdmContract.PINNED;
  private static final JobId JOB =
      new JobId(UUID.fromString("0190f3a0-0000-7000-8000-000000000003"));
  private static final UUID RUN = UUID.fromString("0190f3a0-0000-7000-8000-0000000000cc");
  private static final ManifestFile FILE =
      new ManifestFile(
          "icdm-trades",
          "data-fetch-service-artifacts",
          "runs/run_303/raw/icdm-trades/1/BSE_icdm01102026.csv",
          SourceFormat.CSV,
          "a".repeat(64),
          1024,
          null);
  private static final String CANONICAL_KEY =
      "canonical/" + JOB.value() + "/attempt-1/canonical.jsonl";
  private static final String HEADER =
      "Security Code,Issuer Name,Coupon (%),Maturity Date,LTP,Weighted Average Price,"
          + "Weighted Average Yield,Turnover (Rs. Lakh),ISIN No.,Face Value";

  private final LoadManifest manifests = mock(LoadManifest.class);
  private final SourceObjectReader sources = mock(SourceObjectReader.class);
  private final CanonicalFileStore canonicalFiles = mock(CanonicalFileStore.class);
  private final CanonicalFile canonicalFile = mock(CanonicalFile.class);
  private final RejectedRecordStore rejectedRecords = mock(RejectedRecordStore.class);
  private final JobCompletion completion = mock(JobCompletion.class);
  private final PublishReportedTrades publication = mock(PublishReportedTrades.class);
  private final YieldMetrics yieldMetrics = mock(YieldMetrics.class);
  private final ReportedTradesHandler handler = handler(CONTRACTS);
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger handlerLogger =
      (Logger) LoggerFactory.getLogger(ReportedTradesHandler.class);

  @BeforeEach
  void captureLog() {
    log.start();
    handlerLogger.addAppender(log);
  }

  @AfterEach
  void releaseLog() {
    handlerLogger.detachAppender(log);
  }

  @Test
  void handlesTheReportedTradesDataset() {
    assertThat(handler.dataset())
        .isEqualTo(new DatasetUrn("urn:bond-platform:dataset:bse-icdm-trades"));
  }

  // U-CSV-16: the file's last data record is split, before the blank lines and the footer
  @Test
  void joinedRecordIsPublishedWithWarning() {
    String file = new String(IcdmContract.fixture(), StandardCharsets.UTF_8);
    int lastRecord = file.stripTrailing().lastIndexOf('\n', file.indexOf("\r\n\r\n") - 1);
    int cellEnd = file.indexOf(',', file.indexOf(',', lastRecord) + 1);
    byte[] split =
        (file.substring(0, cellEnd) + "\r " + file.substring(cellEnd))
            .getBytes(StandardCharsets.UTF_8);
    ClaimedJob job = claimed(pinnedVersions());
    givenSource(job, split);
    when(publication.publish(any(), any(), any()))
        .thenReturn(new PublishedReportedTrades(4, 2, new YieldWrite(YieldCounts.none(), 3), 7));

    handler.process(job);

    verify(canonicalFile, times(6)).append(any(CanonicalRow.class));
    assertThat(log.list)
        .first()
        .satisfies(
            event -> {
              assertThat(event.getLevel()).isEqualTo(Level.WARN);
              assertThat(event.getFormattedMessage())
                  .isEqualTo("Split source records joined, joinedRecords=1");
            });
    assertThat(log.list.getLast().getFormattedMessage()).contains("footerRecords=1");
  }

  // I-CSV-11 (handler part), U-YLD-25 (the Reported trades published line)
  @Test
  void publishesEveryAcceptedRowOfTheRealFileThenLogsCountsOnly() {
    ClaimedJob job = claimed(pinnedVersions());
    givenSource(job, IcdmContract.fixture());
    PriceBasisCounts review =
        new PriceBasisCounts(Map.of(new Decision("CLEAN", "DEFAULT"), 4), Map.of("NEW", 4), 0);
    when(publication.publish(any(), any(), any()))
        .thenReturn(
            new PublishedReportedTrades(
                4, 2, new YieldWrite(YieldCounts.none().withBasis(review), 3), 7));

    handler.process(job);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<ReportedTradeSummary>> accepted = ArgumentCaptor.forClass(List.class);
    ArgumentCaptor<JobOutcome> outcome = ArgumentCaptor.forClass(JobOutcome.class);
    InOrder order = inOrder(canonicalFile, completion, publication);
    order.verify(canonicalFile).commit();
    order.verify(completion).recordCanonicalFile(job, CANONICAL_KEY);
    order.verify(publication).publish(eq(job), accepted.capture(), outcome.capture());
    order.verify(canonicalFile).close();
    verify(canonicalFile, times(6)).append(any(CanonicalRow.class));
    verifyNoInteractions(rejectedRecords);
    assertThat(accepted.getValue())
        .extracting(ReportedTradeSummary::isin)
        .hasSize(6)
        .startsWith(Isin.of("INE090A08UF5"))
        .endsWith(Isin.of("INE530L07AS4"));
    assertThat(outcome.getValue())
        .isEqualTo(
            new JobOutcome(
                JobStatus.COMPLETED,
                "{\"sourceRecords\":6,\"acceptedRows\":6,\"invalidRows\":0,\"supersededRows\":0}",
                0));
    assertThat(log.list)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getLevel()).isEqualTo(Level.INFO);
              assertThat(event.getFormattedMessage())
                  .isEqualTo(
                      "Reported trades published, rows=4, untracked=2, footerRecords=1,"
                          + " basisClean=4, basisDirty=0, basisAccreted=0, sourceReported=0,"
                          + " sourceInferred=0,"
                          + " sourceDefault=4, basisNew=4, basisSourceChanged=0, basisChanged=0,"
                          + " basisRecomputedSummaries=0, durationMs=7")
                  .doesNotContain("97.99", "INE090A08UF5");
            });
    // U-YLD-25: the review's metrics are recorded once the publication has committed, as icdm
    InOrder metric = inOrder(publication, yieldMetrics);
    metric.verify(publication).publish(any(), any(), any());
    metric
        .verify(yieldMetrics)
        .record(YieldMetrics.Trigger.ICDM, new YieldWrite(YieldCounts.none().withBasis(review), 3));
  }

  @Test
  void publicationFailureLogsNothingAndPropagates() {
    ClaimedJob job = claimed(pinnedVersions());
    givenSource(job, IcdmContract.fixture());
    when(publication.publish(any(), any(), any())).thenThrow(new IllegalStateException("db"));

    assertThatThrownBy(() -> handler.process(job)).isInstanceOf(IllegalStateException.class);

    assertThat(log.list).isEmpty();
    verifyNoInteractions(yieldMetrics);
    verify(canonicalFile).close();
  }

  // A file with a record after its footer is malformed and fails only this job
  @Test
  void malformedFileFailsWithoutStoringOrPublishing() {
    ClaimedJob job = claimed(pinnedVersions());
    givenSource(
        job,
        (HEADER + "\r\nA1,ISSUER,7.0,01/01/2030,99,99,7,1,INE090A08UF5,1000\r\nA2,ISSUER\r\n")
            .getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> handler.process(job))
        .isInstanceOfSatisfying(
            PermanentFailureException.class, e -> assertThat(e.code()).isEqualTo("MALFORMED_CSV"));
    verify(canonicalFile, never()).commit();
    verifyNoInteractions(completion, publication);
    assertThat(log.list).isEmpty();
  }

  @Test
  void checksumMismatchFailsBeforeAnyCanonicalFileIsStarted() {
    ClaimedJob job = claimed(pinnedVersions());
    when(manifests.load(job)).thenReturn(manifest());
    when(sources.read(FILE)).thenReturn(new SourceRead.ChecksumMismatch(FILE, "size differs"));

    assertThatThrownBy(() -> handler.process(job))
        .isInstanceOfSatisfying(
            PermanentFailureException.class,
            e -> assertThat(e.code()).isEqualTo("CHECKSUM_MISMATCH"));
    verifyNoInteractions(canonicalFiles, publication);
  }

  @Test
  void jobPinnedToOtherContractsIsNotProcessed() {
    ClaimedJob other =
        claimed(
            new PinnedContractVersions(
                new ContractId("bse-icdm-csv", "v0"),
                CONTRACTS.sourceHash(),
                CONTRACTS.mapping().id(),
                CONTRACTS.mappingHash()));

    assertThatThrownBy(() -> handler.process(other)).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(manifests);
  }

  @Test
  void rejectsContractsThatDoNotReadCsvOrDoNotTargetReportedTrades() {
    PinnedContracts json =
        new PinnedContracts(
            new SourceContract.Json(
                new ContractId("nsdl-security-json", "v1"),
                new DatasetUrn("urn:bond-platform:dataset:nsdl-security"),
                1,
                List.of(),
                List.of()),
            "sha256:s",
            CONTRACTS.mapping(),
            "sha256:m");

    assertThatThrownBy(() -> handler(json))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("does not read CSV");
    assertThatThrownBy(() -> handler(BhavcopyContract.PINNED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("reported trade summaries");
  }

  private ReportedTradesHandler handler(PinnedContracts contracts) {
    return new ReportedTradesHandler(
        contracts,
        RuleRegistry.standard(),
        manifests,
        sources,
        canonicalFiles,
        rejectedRecords,
        completion,
        publication,
        yieldMetrics,
        TransactionOperations.withoutTransaction());
  }

  private void givenSource(ClaimedJob job, byte[] content) {
    when(manifests.load(job)).thenReturn(manifest());
    when(sources.read(FILE))
        .thenReturn(new SourceRead.Verified(new VerifiedSource(FILE, content, null, null)));
    when(canonicalFiles.create(any())).thenReturn(canonicalFile);
    when(canonicalFile.commit()).thenReturn(CANONICAL_KEY);
  }

  private static Manifest manifest() {
    return new Manifest(
        "manifest-1",
        CONTRACTS.source().dataset(),
        "exchange/BSE/trade-date/2026-10-01",
        "daily-icdm",
        "evt_1",
        "run_303",
        Map.of("exchangeName", "BSE", "tradeDate", "2026-10-01"),
        "sha256:" + "b".repeat(64),
        List.of(FILE));
  }

  private static PinnedContractVersions pinnedVersions() {
    return new PinnedContractVersions(
        CONTRACTS.source().id(),
        CONTRACTS.sourceHash(),
        CONTRACTS.mapping().id(),
        CONTRACTS.mappingHash());
  }

  private static ClaimedJob claimed(PinnedContractVersions versions) {
    StoredJob job =
        new StoredJob(
            JOB,
            JobStatus.PROCESSING,
            1,
            CONTRACTS.source().dataset(),
            "exchange/BSE/trade-date/2026-10-01",
            "daily-icdm",
            "evt_1",
            "run_303",
            new OrderingGroup("2026-10-01"),
            "{\"exchangeName\":\"BSE\",\"tradeDate\":\"2026-10-01\"}",
            new ManifestLocation(
                "data-fetch-service-artifacts", "runs/run_303/manifest.json", null),
            "sha256:" + "b".repeat(64),
            versions);
    return new ClaimedJob(job, RUN, 1);
  }
}
