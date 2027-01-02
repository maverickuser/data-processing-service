package com.bondplatform.dataprocessing.pipeline.application;

import com.bondplatform.dataprocessing.canonical.application.CanonicalFile;
import com.bondplatform.dataprocessing.canonical.application.CanonicalFileStore;
import com.bondplatform.dataprocessing.canonical.application.RejectedRecordBuffer;
import com.bondplatform.dataprocessing.canonical.application.RejectedRecordStore;
import com.bondplatform.dataprocessing.canonical.domain.CanonicalRun;
import com.bondplatform.dataprocessing.canonical.domain.CsvCanonicalizer;
import com.bondplatform.dataprocessing.contract.application.PinnedContracts;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import com.bondplatform.dataprocessing.job.application.DatasetHandler;
import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.job.application.PermanentFailureException;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.mapping.domain.ReportedTradeSummaryMapper;
import com.bondplatform.dataprocessing.publication.application.PublishReportedTrades;
import com.bondplatform.dataprocessing.publication.application.PublishedReportedTrades;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import com.bondplatform.dataprocessing.source.application.LoadManifest;
import com.bondplatform.dataprocessing.source.application.SourceObjectReader;
import com.bondplatform.dataprocessing.source.domain.Manifest;
import com.bondplatform.dataprocessing.source.domain.ManifestFile;
import com.bondplatform.dataprocessing.source.domain.SourceProblem;
import com.bondplatform.dataprocessing.source.domain.SourceRead;
import com.bondplatform.dataprocessing.source.domain.VerifiedSource;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Processes a BSE reported-trades ({@code icdm}) job from its manifest to its published rows (LLD
 * section 26.1).
 *
 * <p>An attempt reads the one listed CSV and runs stage 1 over the whole file, writing each row to
 * the canonical file and storing quarantined rows in bounded batches, and maps accepted rows. Only
 * then is the canonical file stored. Last, the tracked rows, the price-basis review and the job's
 * outcome are published in one transaction; once it has committed, {@code Reported trades
 * published} is logged and the review's {@code YieldPriceBasis} and {@code icdm} yield metrics are
 * recorded. A file rejected as a whole fails the job without a retry and changes nothing.
 */
public class ReportedTradesHandler implements DatasetHandler {

  private static final Logger LOG = LoggerFactory.getLogger(ReportedTradesHandler.class);

  private final PinnedContracts contracts;
  private final SourceContract.Csv sourceContract;
  private final CsvCanonicalizer canonicalizer;
  private final ReportedTradeSummaryMapper mapper;
  private final LoadManifest manifests;
  private final SourceObjectReader sources;
  private final CanonicalFileStore canonicalFiles;
  private final RejectedRecordStore rejectedRecords;
  private final JobCompletion completion;
  private final PublishReportedTrades publication;
  private final YieldMetrics yieldMetrics;
  private final TransactionOperations transactions;

  /**
   * Creates the handler.
   *
   * @param contracts the dataset's source and mapping contracts, already validated
   * @throws IllegalArgumentException if the source contract does not read CSV, or the mapping
   *     contract does not produce reported trade summaries
   */
  public ReportedTradesHandler(
      PinnedContracts contracts,
      RuleRegistry rules,
      LoadManifest manifests,
      SourceObjectReader sources,
      CanonicalFileStore canonicalFiles,
      RejectedRecordStore rejectedRecords,
      JobCompletion completion,
      PublishReportedTrades publication,
      YieldMetrics yieldMetrics,
      TransactionOperations transactions) {
    if (!(contracts.source() instanceof SourceContract.Csv csv)) {
      throw new IllegalArgumentException(
          contracts.source().id() + " does not read CSV, so this handler cannot process it");
    }
    this.contracts = contracts;
    this.sourceContract = csv;
    this.canonicalizer = new CsvCanonicalizer(csv, rules);
    this.mapper = new ReportedTradeSummaryMapper(contracts.mapping());
    this.manifests = manifests;
    this.sources = sources;
    this.canonicalFiles = canonicalFiles;
    this.rejectedRecords = rejectedRecords;
    this.completion = completion;
    this.publication = publication;
    this.yieldMetrics = yieldMetrics;
    this.transactions = transactions;
  }

  @Override
  public DatasetUrn dataset() {
    return sourceContract.dataset();
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if the job was pinned to contracts this deployment does not hold;
   *     the attempt is retried, so a deployment that restores them can still process the job
   */
  @Override
  public void process(ClaimedJob job) {
    DeployedContracts.require(contracts, job.job().contracts());
    Manifest manifest = manifests.load(job);
    ManifestFile file = manifest.files().get(0);
    VerifiedSource source =
        switch (sources.read(file)) {
          case SourceRead.Verified verified -> verified.source();
          case SourceRead.ChecksumMismatch mismatch ->
              throw new PermanentFailureException(
                  SourceProblem.Code.CHECKSUM_MISMATCH.name(), mismatch.detail());
        };
    CanonicalRun run =
        new CanonicalRun(
            job.job().id(),
            job.attemptNumber(),
            TradeDate.parseIso(DeployedContracts.input(manifest, "tradeDate")).value(),
            file.bucket(),
            file.key(),
            sourceContract.id().name(),
            contracts.mapping().id().name());
    ExchangeName exchange = ExchangeName.of(DeployedContracts.input(manifest, "exchangeName"));
    List<ReportedTradeSummary> accepted = new ArrayList<>();
    try (CanonicalFile canonical = canonicalFiles.create(run)) {
      RejectedRecordBuffer rejected =
          new RejectedRecordBuffer(
              (batchRun, runId, rows) ->
                  transactions.executeWithoutResult(
                      status -> rejectedRecords.saveAll(batchRun, runId, rows)),
              run,
              job.runId(),
              sourceContract.duplicateKey());
      CsvCanonicalizer.Outcome outcome =
          canonicalizer.canonicalize(
              source::open,
              row -> {
                canonical.append(row);
                rejected.add(row);
                mapper.map(run, exchange, row).ifPresent(accepted::add);
              });
      switch (outcome) {
        case CsvCanonicalizer.Outcome.Rejected rejection ->
            throw new PermanentFailureException(
                rejection.rejection().code().name(), rejection.rejection().detail());
        case CsvCanonicalizer.Outcome.Completed completed -> {
          if (completed.joinedRecords() > 0) {
            LOG.warn("Split source records joined, joinedRecords={}", completed.joinedRecords());
          }
          rejected.flush();
          completion.recordCanonicalFile(job, canonical.commit());
          PublishedReportedTrades published =
              publication.publish(job, accepted, completed.counts().outcome(rejected.issueCount()));
          // Committed: the line describes rows that exist. Counts only, never a price or an ISIN.
          LOG.info(
              "Reported trades published, rows={}, untracked={}, footerRecords={}, {},"
                  + " durationMs={}",
              published.rows(),
              published.untracked(),
              completed.footerRecords(),
              published.review().counts().basis().logFields(),
              published.durationMillis());
          yieldMetrics.record(YieldMetrics.Trigger.ICDM, published.review());
        }
      }
    }
  }
}
