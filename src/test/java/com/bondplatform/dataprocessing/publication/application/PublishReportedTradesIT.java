package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.job.application.JobRunRepository;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The reported-trades publication against PostgreSQL, with the deployed (no-op) price-basis
 * reviewer: U-YLD-24's publication part and I-CSV-11's failure injection on {@code
 * security_reported_trade_summaries}. The job is a bhavcopy job, because this layer does not yet
 * admit the reported-trades dataset; the publication reads only its ID and attempt.
 */
class PublishReportedTradesIT extends PostgresIntegrationTest {

  private static final String TRACKED = "INE090A08UF5";
  private static final String OTHER_TRACKED = "INE261F08EI9";
  private static final String UNTRACKED = "INE530L07AS4";

  @Autowired private AdmitSubmission admitSubmission;
  @Autowired private JobRunRepository jobRuns;
  @Autowired private TransactionOperations transactions;
  @Autowired private PublishReportedTrades publish;

  @AfterEach
  void removeTheInjectedFailure() {
    jdbc.sql(
            "DROP TRIGGER IF EXISTS fail_reported_trade_write"
                + " ON securities_data.security_reported_trade_summaries")
        .update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.fail_reported_trade_write()").update();
  }

  @Test
  void publishesTrackedRowsSkipsUntrackedOnesAndCreatesNoSecurityOrEvent() {
    track(TRACKED, OTHER_TRACKED);
    ClaimedJob job = start("run_icdm_1");
    long events = count("data_processing.outbox_events");

    PublishedReportedTrades published =
        publish.publish(
            job,
            List.of(
                row(job, OTHER_TRACKED, "99.99"),
                row(job, UNTRACKED, "101.22"),
                row(job, TRACKED, "97.99")),
            outcome());

    assertThat(published.rows()).isEqualTo(2);
    assertThat(published.untracked()).isOne();
    // The tracked bonds have no BSE summary, so the wired reviewer decides nothing (D-2b2).
    assertThat(published.review().counts().basis()).isEqualTo(PriceBasisCounts.none());
    assertThat(published.review().counts().total()).isZero();
    assertThat(storedPrices())
        .containsExactly(
            Map.of("isin", TRACKED, "price", new BigDecimal("97.99")),
            Map.of("isin", OTHER_TRACKED, "price", new BigDecimal("99.99")));
    assertThat(
            jdbc.sql("SELECT isin FROM securities_data.securities ORDER BY isin")
                .query(String.class)
                .list())
        .containsExactly(TRACKED, OTHER_TRACKED);
    assertThat(count("data_processing.outbox_events")).isEqualTo(events);
    assertThat(jobStatus(job)).isEqualTo("COMPLETED");
    assertThat(count("securities_data.security_price_bases")).isZero();
  }

  @Test
  void republishingOverwritesWithNullsAndKeepsTheCreationTime() {
    track(TRACKED);
    ClaimedJob first = start("run_icdm_2");
    publish.publish(first, List.of(row(first, TRACKED, "97.99")), outcome());
    final Instant created = createdAt();
    ClaimedJob second = start("run_icdm_3");

    publish.publish(second, List.of(row(second, TRACKED, null)), outcome());

    Map<String, Object> stored =
        jdbc.sql(
                "SELECT weighted_average_price, source_request_id"
                    + " FROM securities_data.security_reported_trade_summaries")
            .query()
            .singleRow();
    assertThat(stored.get("weighted_average_price")).isNull();
    assertThat(stored.get("source_request_id")).isEqualTo(second.job().id().value());
    assertThat(createdAt()).isEqualTo(created);
  }

  // I-CSV-11, failure injection on security_reported_trade_summaries: the second row of the batch
  // fails after the first was written, so the first must be rolled back with it
  @Test
  void databaseFailureRollsTheReportedTradesBackAndTheRetryStoresThem() {
    track(TRACKED, OTHER_TRACKED);
    ClaimedJob job = start("run_icdm_4");
    List<ReportedTradeSummary> rows =
        List.of(row(job, OTHER_TRACKED, "99.99"), row(job, TRACKED, "97.99"));
    injectFailure(OTHER_TRACKED);

    assertThatThrownBy(() -> publish.publish(job, rows, outcome()))
        .isInstanceOf(DataAccessException.class);

    assertThat(count("securities_data.security_reported_trade_summaries")).isZero();
    assertThat(jobStatus(job)).isEqualTo("PROCESSING");
    removeTheInjectedFailure();

    publish.publish(job, rows, outcome());

    assertThat(count("securities_data.security_reported_trade_summaries")).isEqualTo(2);
    assertThat(jobStatus(job)).isEqualTo("COMPLETED");
  }

  // The job is finished last: an attempt that is no longer current rolls back the stored rows
  @Test
  void attemptThatIsNoLongerCurrentStoresNothing() {
    track(TRACKED, OTHER_TRACKED);
    ClaimedJob job = start("run_icdm_5");
    ClaimedJob stale = new ClaimedJob(job.job(), UUID.randomUUID(), job.attemptNumber() + 1);

    assertThatThrownBy(
            () ->
                publish.publish(
                    stale,
                    List.of(row(stale, TRACKED, "97.99"), row(stale, OTHER_TRACKED, "99.99")),
                    outcome()))
        .isInstanceOf(IllegalStateException.class);

    assertThat(count("securities_data.security_reported_trade_summaries")).isZero();
    assertThat(jobStatus(job)).isEqualTo("PROCESSING");
  }

  /** Makes every write of the given ISIN's row fail, and no other. */
  private void injectFailure(String isin) {
    jdbc.sql(
            "CREATE FUNCTION securities_data.fail_reported_trade_write() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected failure'; END $$")
        .update();
    jdbc.sql(
            "CREATE TRIGGER fail_reported_trade_write BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_reported_trade_summaries FOR EACH ROW"
                + " WHEN (NEW.isin = '"
                + isin
                + "') EXECUTE FUNCTION securities_data.fail_reported_trade_write()")
        .update();
  }

  private void track(String... isins) {
    for (String isin : isins) {
      jdbc.sql(
              "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                  + " VALUES (:isin, now(), now())")
          .param("isin", isin)
          .update();
    }
  }

  private ClaimedJob start(String fetchRunId) {
    Map<String, Object> event = SubmissionEvents.bse(fetchRunId, "2026-10-01");
    JobId id = admitSubmission.admit(SubmissionEvents.submissionOf(event), event).jobId();
    UUID runId = UUID.randomUUID();
    return Objects.requireNonNull(
        transactions.execute(
            status -> {
              var job = jobRuns.lockForRun(id).orElseThrow();
              jobRuns.startRun(id, runId, 1, Instant.parse("2026-10-01T15:00:00Z"));
              return new ClaimedJob(job, runId, 1);
            }));
  }

  private static ReportedTradeSummary row(ClaimedJob job, String isin, @Nullable String price) {
    return new ReportedTradeSummary(
        Isin.of(isin),
        TradeDate.parseIso("2026-10-01"),
        ExchangeName.of("BSE"),
        "667IBL28",
        new BigDecimal("6.67"),
        LocalDate.of(2028, 11, 26),
        price == null ? null : new BigDecimal(price),
        price == null ? null : new BigDecimal(price),
        new BigDecimal("7.69"),
        new BigDecimal("20000.00"),
        new BigDecimal("1000000.00"),
        new SourceReference(job.job().id(), "BSE_icdm01102026.csv", "2"));
  }

  private static JobOutcome outcome() {
    return new JobOutcome(
        JobStatus.COMPLETED,
        "{\"sourceRecords\":3,\"acceptedRows\":3,\"invalidRows\":0,\"supersededRows\":0}",
        0);
  }

  private List<Map<String, Object>> storedPrices() {
    return jdbc.sql(
            "SELECT isin, weighted_average_price AS price"
                + " FROM securities_data.security_reported_trade_summaries ORDER BY isin")
        .query()
        .listOfRows();
  }

  private Instant createdAt() {
    return jdbc.sql("SELECT created_at FROM securities_data.security_reported_trade_summaries")
        .query(OffsetDateTime.class)
        .single()
        .toInstant();
  }

  private String jobStatus(ClaimedJob job) {
    return jdbc.sql("SELECT status FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.job().id().value())
        .query(String.class)
        .single();
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }
}
