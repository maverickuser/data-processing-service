package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.admission.application.ReadmissionBatch;
import com.bondplatform.dataprocessing.admission.application.ReadmissionCounts;
import com.bondplatform.dataprocessing.admission.application.ReadmissionTelemetry;
import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.application.ReprocessCatchUp;
import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.admission.domain.ReprocessStopReason;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.application.RunJob;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.operations.application.StuckJobFailer;
import com.bondplatform.dataprocessing.outbox.adapter.aws.ElasticMq;
import com.bondplatform.dataprocessing.outbox.adapter.persistence.JdbcOutboxEventStore;
import com.bondplatform.dataprocessing.outbox.application.OutboxDispatcher;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.source.adapter.aws.S3Mock;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case I-ADM-08 (decision 0026 as amended by 0027): stored NSDL and BSE jobs readmitted under
 * the current contracts and run by the real worker against PostgreSQL, an S3-compatible server
 * holding the fetch service's manifests and files, and an SQS-compatible job queue; and the failure
 * injections of LLD section 25.3: a refused send, the sweep coming first, a commit left unsent, a
 * held admission lock and a terminated connection.
 */
class ReadmitStoredJobsIT extends PostgresIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String SOURCE_BUCKET = "data-fetch-service-artifacts";
  private static final String CANONICAL_BUCKET = "data-processing-service-canonical";
  private static final String ISIN = "INE999Z07012";
  private static final String BSE_DATASET = "urn:bond-platform:dataset:bse-debt-trades";
  private static final String ICDM_DATASET = "urn:bond-platform:dataset:bse-icdm-trades";
  private static final List<String> FILES =
      List.of(
          "isin-details",
          "instrument-details",
          "coupon-details",
          "credit-ratings",
          "listings",
          "redemptions");
  private static final Set<String> TERMINAL =
      Set.of("COMPLETED", "COMPLETED_WITH_ERRORS", "FAILED");
  private static final ReprocessLabel LABEL = new ReprocessLabel("bond-page-data-1");
  private static final S3Client S3 = S3Mock.client();
  private static final SqsClient SQS = ElasticMq.client();
  private static final String JOBS = createJobQueue();
  private static final String DETAILS =
      SQS.createQueue(request -> request.queueName("readmit-details")).queueUrl();

  @Autowired private AdmitSubmission admitSubmission;
  @Autowired private ReadmitStoredJobs readmitStoredJobs;
  @Autowired private RunJob runJob;
  @Autowired private StuckJobFailer stuckJobFailer;
  @Autowired private OutboxDispatcher dispatcher;
  @Autowired private ContractRegistry contracts;
  @Autowired private IngestionRequestRepository requests;
  @Autowired private JdbcOutboxEventStore jdbcOutbox;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private DataSource dataSource;

  private final Metrics noMetrics = (metric, value, dimensions) -> {};
  private WorkerPump pump;

  @DynamicPropertySource
  static void useTestStorageAndQueues(DynamicPropertyRegistry registry) {
    registry.add("data-processing.sources.endpoint", () -> S3Mock.endpoint().toString());
    registry.add("data-processing.queues.endpoint", () -> ElasticMq.endpoint().toString());
    registry.add("data-processing.queues.file-processing-url", () -> JOBS);
    registry.add("data-processing.queues.security-details-url", () -> DETAILS);
  }

  @BeforeEach
  void emptyQueuesAndCreateBuckets() {
    SQS.purgeQueue(request -> request.queueUrl(JOBS));
    SQS.purgeQueue(request -> request.queueUrl(DETAILS));
    S3Mock.createBucket(S3, SOURCE_BUCKET);
    S3Mock.createBucket(S3, CANONICAL_BUCKET);
    pump = new WorkerPump(SQS, JOBS, runJob);
  }

  // I-ADM-08: an NSDL job completed under v4 is readmitted under v6, the worker reads the same
  // manifest and files, the manifest check passes, and the v5 fields are stored; the event is sent
  // once; a rerun with the same label admits nothing, while the job is queued and once it completed
  @Test
  void storedNsdlJobIsProcessedAgainUnderTheCurrentContracts() {
    JobId original = completedUnderV4("run_r1", ISIN);
    assertThat(securityName()).isEmpty();

    ReadmissionCounts counts = countsOf(ReprocessDataset.NSDL, LABEL, null);

    assertThat(counts).isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    Map<String, Object> job = reprocessJobOf(original);
    JobId readmitted = new JobId((UUID) Objects.requireNonNull(job.get("id")));
    assertThat(job)
        .containsEntry("event_id", "urn:bond-platform:reprocess:bond-page-data-1:" + original)
        .containsEntry("run_id", "run_r1")
        .containsEntry("manifest_key", "runs/run_r1/manifest.json")
        .containsEntry("source_contract_version", "v6")
        .containsEntry("mapping_contract_version", "v6")
        .containsEntry("status", "QUEUED");
    // The stored event is the original's with only its id replaced.
    assertThat((String) job.get("submission_event"))
        .isEqualTo(
            ((String) Objects.requireNonNull(originalRow(original).get("submission_event")))
                .replace(
                    "urn:bond-platform:submission:run_r1",
                    "urn:bond-platform:reprocess:bond-page-data-1:" + original));
    assertThat(outboxOf(readmitted)).containsExactly("DELIVERED");
    assertThat(messagesWaiting()).isEqualTo(1);
    // A rerun while the reprocess job is still queued skips the group (step 4) and admits nothing.
    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobCount()).isEqualTo(2);

    pump.until(() -> TERMINAL.contains(statusOf(readmitted)));

    assertThat(statusOf(readmitted)).isEqualTo("COMPLETED");
    assertThat(securityName())
        .containsExactly("SAMPLE HOUSING FINANCE LIMITED TR-I SR-V 9.4 NCD 12JL28");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM data_processing.source_files"
                        + " WHERE ingestion_request_id = :id AND object_key LIKE 'runs/run_r1/%'")
                .param("id", readmitted.value())
                .query(Long.class)
                .single())
        .isEqualTo(FILES.size());
    assertThat(messagesWaiting()).isZero();

    ReadmissionCounts rerun = countsOf(ReprocessDataset.NSDL, LABEL, null);

    assertThat(rerun).isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobCount()).isEqualTo(2);
    assertThat(outboxCount()).isEqualTo(2);
  }

  // I-JSON-20 (decision 0038): a reprocess adds the terms without changing stored cash flows; one
  // whose stored file has gone fails SOURCE_NOT_FOUND and changes nothing
  @Test
  void reprocessAddsTheTermsWithoutChangingCashFlows() {
    processedUnderV4("run_r1", ISIN);
    jdbc.sql("UPDATE securities_data.securities SET coupon_basis = NULL").update();
    final List<String> cashFlows = cashFlows();
    assertThat(cashFlows).isNotEmpty();

    countsOf(ReprocessDataset.NSDL, LABEL, null);
    pump.until(() -> messagesWaiting() == 0);

    assertThat(couponBasis()).containsExactly("Fixed Interest");
    assertThat(cashFlows()).isEqualTo(cashFlows);
  }

  // I-JSON-20
  @Test
  void reprocessWithoutItsStoredFileFailsAndChangesNothing() {
    final JobId original = processedUnderV4("run_r1", ISIN);
    jdbc.sql("UPDATE securities_data.securities SET coupon_basis = NULL").update();
    final List<String> cashFlows = cashFlows();
    S3
        .listObjectsV2(request -> request.bucket(SOURCE_BUCKET).prefix("runs/run_r1/"))
        .contents()
        .stream()
        .filter(object -> object.key().endsWith("_coupon-details.json"))
        .forEach(
            object -> S3.deleteObject(request -> request.bucket(SOURCE_BUCKET).key(object.key())));

    countsOf(ReprocessDataset.NSDL, LABEL, null);
    JobId readmitted = new JobId((UUID) Objects.requireNonNull(reprocessJobOf(original).get("id")));
    pump.until(() -> TERMINAL.contains(statusOf(readmitted)));

    assertThat(statusOf(readmitted)).isEqualTo("FAILED");
    assertThat(
            jdbc.sql(
                    "SELECT failure_code FROM data_processing.processing_runs"
                        + " WHERE ingestion_request_id = :id")
                .param("id", readmitted.value())
                .query(String.class)
                .list())
        .containsExactly("SOURCE_NOT_FOUND");
    assertThat(couponBasis()).isEmpty();
    assertThat(cashFlows()).isEqualTo(cashFlows);
  }

  private List<String> couponBasis() {
    return jdbc.sql(
            "SELECT coupon_basis FROM securities_data.securities WHERE coupon_basis IS NOT NULL")
        .query(String.class)
        .list();
  }

  private List<String> cashFlows() {
    return jdbc.sql(
            "SELECT c.ctid::text || ' ' || c.xmin::text"
                + " FROM securities_data.security_cash_flows c ORDER BY 1")
        .query(String.class)
        .list();
  }

  // I-ADM-08: a group with a newer queued live job is skipped
  @Test
  void groupWithANewerQueuedJobIsSkipped() {
    completedUnderV4("run_r1", ISIN);
    submit("run_r2", ISIN);
    long before = jobCount();

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobCount()).isEqualTo(before);
  }

  // I-ADM-08: a readmitted job whose manifest has gone fails SOURCE_NOT_FOUND and changes no data;
  // the rerun reports it PREVIOUSLY_FAILED and a new label readmits it again
  @Test
  void readmittedJobWithoutItsManifestFailsAndChangesNothing() {
    JobId original = submit("run_r1", ISIN);
    pump.until(() -> TERMINAL.contains(statusOf(original)));
    pinToV4(original);
    final Map<String, Object> before = security();
    S3.deleteObject(request -> request.bucket(SOURCE_BUCKET).key("runs/run_r1/manifest.json"));

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    JobId readmitted = new JobId((UUID) Objects.requireNonNull(reprocessJobOf(original).get("id")));
    pump.until(() -> TERMINAL.contains(statusOf(readmitted)));

    assertThat(statusOf(readmitted)).isEqualTo("FAILED");
    assertThat(
            jdbc.sql(
                    "SELECT failure_code FROM data_processing.processing_runs"
                        + " WHERE ingestion_request_id = :id")
                .param("id", readmitted.value())
                .query(String.class)
                .list())
        .containsExactly("SOURCE_NOT_FOUND");
    assertThat(security()).isEqualTo(before);

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 1, 0));
    assertThat(countsOf(ReprocessDataset.NSDL, new ReprocessLabel("bond-page-data-2"), null))
        .isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
  }

  // I-ADM-08 (decision 0027): in one trade-date group, reported-trades jobs, completed or queued,
  // neither hide the bhavcopy nor are readmitted by a BSE run
  @Test
  void reportedTradesJobsNeitherBlockNorAreReadmitted() {
    final UUID bhavcopy =
        storedJob("run_f1", BSE_DATASET, "trade-date:2026-12-01", "COMPLETED", "v2");
    storedJob("run_i1", ICDM_DATASET, "trade-date:2026-12-01", "COMPLETED", "v1");
    storedJob("run_i2", ICDM_DATASET, "trade-date:2026-12-01", "QUEUED", "v1");
    storedJob("run_i3", ICDM_DATASET, "trade-date:2026-12-02", "COMPLETED", "v1");

    ReadmissionCounts counts = countsOf(ReprocessDataset.BSE, LABEL, null);

    assertThat(counts).isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    assertThat(
            jdbc.sql(
                    "SELECT idempotency_key || ' ' || dataset_urn || ' ' || source_contract_version"
                        + " FROM data_processing.ingestion_requests"
                        + " WHERE idempotency_key LIKE 'reprocess:%'")
                .query(String.class)
                .list())
        .containsExactly("reprocess:bond-page-data-1:" + bhavcopy + " " + BSE_DATASET + " v3");
  }

  // I-ADM-08: a BSE bhavcopy completed under v2 is readmitted under v3; the worker reads the same
  // manifest and file and stores the short names v2 did not select
  @Test
  void storedBhavcopyIsProcessedAgainUnderTheCurrentContracts() {
    JobId original = bhavcopy("run_f1");
    assertThat(statusOf(original)).isEqualTo("COMPLETED_WITH_ERRORS");
    jdbc.sql(
            "UPDATE securities_data.security_daily_market_summaries SET security_short_name = NULL")
        .update();
    jdbc.sql(
            "UPDATE data_processing.ingestion_requests SET source_contract_version = 'v2',"
                + " mapping_contract_version = 'v2', submitted_at = now() - interval '1 day'"
                + " WHERE id = :id")
        .param("id", original.value())
        .update();

    assertThat(countsOf(ReprocessDataset.BSE, LABEL, null))
        .isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    Map<String, Object> job = reprocessJobOf(original);
    JobId readmitted = new JobId((UUID) Objects.requireNonNull(job.get("id")));
    assertThat(job)
        .containsEntry("run_id", "run_f1")
        .containsEntry("manifest_key", "runs/run_f1/manifest.json")
        .containsEntry("source_contract_version", "v3")
        .containsEntry("mapping_contract_version", "v3");
    pump.until(() -> TERMINAL.contains(statusOf(readmitted)));

    assertThat(statusOf(readmitted)).isEqualTo("COMPLETED_WITH_ERRORS");
    assertThat(
            jdbc.sql(
                    "SELECT security_short_name"
                        + " FROM securities_data.security_daily_market_summaries"
                        + " WHERE isin = 'INE001A07AB1'")
                .query(String.class)
                .list())
        .containsExactly("ALPHAFIN27");
  }

  // I-ADM-08: with the job queue refusing sends after the group's commit, the job stays queued
  // with its event pending and the batch ends SEND_FAILED; a live submission to the group waits
  // behind it; a rerun with the label delivers both in order before admitting, and both complete
  @Test
  void failedSendIsDeliveredByTheNextInvocationWithTheLiveJobBehindIt() {
    final JobId original = completedUnderV4("run_r1", ISIN);
    JobId readmitted;
    JobId live;
    stopJobQueue();
    try {
      ReadmissionBatch stopped = run(ReprocessDataset.NSDL, LABEL, null);

      assertThat(stopped)
          .isEqualTo(
              new ReadmissionBatch(
                  false,
                  new OrderingGroup("isin:" + ISIN),
                  ReprocessStopReason.SEND_FAILED,
                  new ReadmissionCounts(1, 0, 0, 0),
                  1,
                  0));
      readmitted = new JobId((UUID) Objects.requireNonNull(reprocessJobOf(original).get("id")));
      assertThat(statusOf(readmitted)).isEqualTo("QUEUED");
      assertThat(outboxOf(readmitted)).containsExactly("PENDING");
      live = submit("run_r2", ISIN);
      assertThat(outboxOf(live)).containsExactly("PENDING");
    } finally {
      startJobQueue();
    }

    ReadmissionBatch rerun = run(ReprocessDataset.NSDL, LABEL, null);

    assertThat(rerun)
        .isEqualTo(new ReadmissionBatch(true, null, null, new ReadmissionCounts(0, 0, 0, 1), 0, 2));
    assertThat(queuedJobs()).containsExactly(readmitted.toString(), live.toString());
    pump.until(() -> TERMINAL.contains(statusOf(readmitted)) && TERMINAL.contains(statusOf(live)));
    assertThat(statusOf(readmitted)).isEqualTo("COMPLETED");
    assertThat(statusOf(live)).isEqualTo("COMPLETED");
    assertThat(jobCount()).isEqualTo(3);
  }

  // I-ADM-08: when the sweeper comes first it fails both waiting jobs as stuck and delivers their
  // events, which the worker drops; no data changes and a new label readmits the group
  @Test
  void sweepBeforeTheRerunFailsTheWaitingJobsAndANewLabelReadmits() {
    final JobId original = completedUnderV4("run_r1", ISIN);
    JobId readmitted;
    JobId live;
    stopJobQueue();
    try {
      run(ReprocessDataset.NSDL, LABEL, null);
      readmitted = new JobId((UUID) Objects.requireNonNull(reprocessJobOf(original).get("id")));
      live = submit("run_r2", ISIN);
    } finally {
      startJobQueue();
    }
    // The clock is past the hour: nothing of either job has moved since, and their events are due.
    jdbc.sql(
            "UPDATE data_processing.ingestion_requests"
                + " SET submitted_at = now() - interval '2 hours' WHERE status = 'QUEUED'")
        .update();
    jdbc.sql(
            "UPDATE data_processing.outbox_events SET next_attempt_at = now() - interval '1 minute'"
                + " WHERE status = 'PENDING'")
        .update();

    assertThat(stuckJobFailer.failStuckJobs()).isEqualTo(2);
    assertThat(dispatcher.sweep()).isEqualTo(2);
    pump.until(() -> messagesWaiting() == 0);

    assertThat(statusOf(readmitted)).isEqualTo("FAILED");
    assertThat(statusOf(live)).isEqualTo("FAILED");
    assertThat(
            jdbc.sql("SELECT count(*) FROM data_processing.processing_runs")
                .query(Long.class)
                .single())
        .isZero();
    assertThat(securityName()).isEmpty();
    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 1, 0));
    assertThat(countsOf(ReprocessDataset.NSDL, new ReprocessLabel("bond-page-data-2"), null))
        .isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
  }

  // I-ADM-08: a commit whose connection was lost before the send leaves the job queued with its
  // event never attempted; the resumed run skips the group (step 4) and its catch-up sends it
  @Test
  void committedButUnsentGroupIsSkippedOnResumeAndItsEventSent() {
    JobId original = completedUnderV4("run_r1", ISIN);
    // The same use case, recording its event without the after-commit send: the state a commit
    // leaves when its connection is lost before the invocation can send.
    ReadmitStoredJobs withoutSend =
        new ReadmitStoredJobs(
            contracts,
            requests,
            jdbcOutbox,
            jdbcOutbox,
            new ReprocessCatchUp(
                requests,
                jdbcOutbox,
                dispatcher,
                new ReadmissionTelemetry(noMetrics),
                Clock.systemUTC()),
            new ReadmissionTelemetry(noMetrics),
            readCommitted(),
            Clock.systemUTC(),
            UUID::randomUUID);
    assertThat(
            withoutSend.readmitGroup(
                ReprocessDataset.NSDL, LABEL, new OrderingGroup("isin:" + ISIN)))
        .isEqualTo(ReadmissionOutcome.ADMITTED);
    JobId readmitted = new JobId((UUID) Objects.requireNonNull(reprocessJobOf(original).get("id")));
    assertThat(outboxOf(readmitted)).containsExactly("PENDING");
    assertThat(messagesWaiting()).isZero();

    ReadmissionBatch resumed = run(ReprocessDataset.NSDL, LABEL, null);

    assertThat(resumed)
        .isEqualTo(new ReadmissionBatch(true, null, null, new ReadmissionCounts(0, 0, 0, 1), 0, 1));
    assertThat(outboxOf(readmitted)).containsExactly("DELIVERED");
    pump.until(() -> TERMINAL.contains(statusOf(readmitted)));
    assertThat(statusOf(readmitted)).isEqualTo("COMPLETED");
  }

  // I-ADM-08: a second session holding a group's admission lock ends the batch LOCK_TIMEOUT after
  // 5 seconds with nothing of that group stored; the next invocation from nextGroup admits it
  @Test
  void heldAdmissionLockEndsTheBatchAndTheResumeAdmitsTheGroupOnce() throws SQLException {
    threeBhavcopyGroups();
    ReadmissionBatch stopped;
    try (Connection holder = holdAdmissionLock("trade-date:2026-12-02")) {
      long started = System.nanoTime();

      stopped = run(ReprocessDataset.BSE, LABEL, null);

      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isGreaterThan(Duration.ofSeconds(4));
      holder.rollback();
    }
    assertThat(stopped)
        .isEqualTo(
            new ReadmissionBatch(
                false,
                new OrderingGroup("trade-date:2026-12-01"),
                ReprocessStopReason.LOCK_TIMEOUT,
                new ReadmissionCounts(1, 0, 0, 0),
                0,
                0));
    assertThat(reprocessGroups()).containsExactly("trade-date:2026-12-01");

    assertThat(countsOf(ReprocessDataset.BSE, LABEL, stopped.nextGroup()))
        .isEqualTo(new ReadmissionCounts(2, 0, 0, 0));
    assertThat(reprocessGroups())
        .containsExactly("trade-date:2026-12-01", "trade-date:2026-12-02", "trade-date:2026-12-03");
  }

  // I-ADM-08: the database connection terminated mid-batch ends it DATABASE_ERROR with the groups
  // committed before kept; resuming from nextGroup admits each remaining group once
  @Test
  void terminatedConnectionEndsTheBatchAndTheResumeAdmitsEachGroupOnce() throws Exception {
    threeBhavcopyGroups();
    ReadmissionBatch stopped;
    try (Connection holder = holdAdmissionLock("trade-date:2026-12-02")) {
      final CompletableFuture<ReadmissionBatch> batch =
          CompletableFuture.supplyAsync(() -> run(ReprocessDataset.BSE, LABEL, null));
      Integer waiting = null;
      for (int poll = 0; waiting == null && poll < 40; poll++) {
        Thread.sleep(100);
        waiting =
            jdbc.sql(
                    "SELECT pid FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                        + " AND wait_event = 'advisory' AND pid <> pg_backend_pid()")
                .query(Integer.class)
                .optional()
                .orElse(null);
      }
      assertThat(waiting).as("a batch waiting for the admission lock").isNotNull();
      jdbc.sql("SELECT pg_terminate_backend(:pid)").param("pid", waiting).query().singleRow();

      stopped = batch.get(30, TimeUnit.SECONDS);
      holder.rollback();
    }
    assertThat(stopped.stopReason()).isEqualTo(ReprocessStopReason.DATABASE_ERROR);
    assertThat(stopped.nextGroup()).isEqualTo(new OrderingGroup("trade-date:2026-12-01"));
    assertThat(stopped.counts()).isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    assertThat(reprocessGroups()).containsExactly("trade-date:2026-12-01");

    assertThat(countsOf(ReprocessDataset.BSE, LABEL, stopped.nextGroup()))
        .isEqualTo(new ReadmissionCounts(2, 0, 0, 0));
    assertThat(reprocessGroups())
        .containsExactly("trade-date:2026-12-01", "trade-date:2026-12-02", "trade-date:2026-12-03");
  }

  /** Stores completed v2 bhavcopy jobs for 1 to 3 December, without files: none of them runs. */
  private void threeBhavcopyGroups() {
    for (int day = 1; day <= 3; day++) {
      storedJob("run_f" + day, BSE_DATASET, "trade-date:2026-12-0" + day, "COMPLETED", "v2");
    }
  }

  /**
   * Opens a second session that holds the group's admission lock until its transaction ends; the
   * caller rolls it back.
   */
  private Connection holdAdmissionLock(String group) throws SQLException {
    Connection holder = dataSource.getConnection();
    holder.setAutoCommit(false);
    try (PreparedStatement lock =
        holder.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
      lock.setString(1, group);
      lock.executeQuery().close();
    }
    return holder;
  }

  private List<String> reprocessGroups() {
    return jdbc.sql(
            "SELECT ordering_group FROM data_processing.ingestion_requests"
                + " WHERE idempotency_key LIKE 'reprocess:%' ORDER BY ordering_group")
        .query(String.class)
        .list();
  }

  private TransactionTemplate readCommitted() {
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    return transactions;
  }

  /** The job queue refuses sends: it no longer exists. */
  private static void stopJobQueue() {
    SQS.deleteQueue(request -> request.queueUrl(JOBS));
  }

  /** The job queue accepts sends again, at the same URL. */
  private static void startJobQueue() {
    assertThat(createJobQueue()).isEqualTo(JOBS);
  }

  private static String createJobQueue() {
    return SQS.createQueue(
            request ->
                request
                    .queueName("readmit-jobs.fifo")
                    .attributes(Map.of(QueueAttributeName.FIFO_QUEUE, "true")))
        .queueUrl();
  }

  /** Returns the jobs of the messages on the job queue, in order, leaving them there. */
  private List<String> queuedJobs() {
    List<Message> messages =
        SQS.receiveMessage(
                request -> request.queueUrl(JOBS).maxNumberOfMessages(10).waitTimeSeconds(1))
            .messages();
    messages.forEach(
        message ->
            SQS.changeMessageVisibility(
                request ->
                    request
                        .queueUrl(JOBS)
                        .receiptHandle(message.receiptHandle())
                        .visibilityTimeout(0)));
    return messages.stream()
        .map(message -> JSON.readTree(message.body()).get("jobId").asString())
        .toList();
  }

  /** Stores the golden bhavcopy of 1 January 2026 and its manifest, submits it and runs it. */
  private JobId bhavcopy(String runId) {
    byte[] content = bseSample();
    final Map<String, Object> submission = SubmissionEvents.bse(runId, "2026-01-01");
    String key = "runs/" + runId + "/raw/debt-bhavcopy/1/BSE_fgroup01012026.csv";
    put(key, content);
    Map<String, Object> file = new LinkedHashMap<>();
    file.put("job_id", "debt-bhavcopy");
    file.put("bucket", SOURCE_BUCKET);
    file.put("key", key);
    file.put("format", "csv");
    file.put("sha256", sha256(content));
    file.put("size_bytes", content.length);
    @SuppressWarnings("unchecked")
    Map<String, Object> data = new LinkedHashMap<>((Map<String, Object>) submission.get("data"));
    data.remove("manifest");
    data.put("files", List.of(file));
    Map<String, Object> manifest = new LinkedHashMap<>(submission);
    manifest.put("data", data);
    put("runs/" + runId + "/manifest.json", JSON.writeValueAsBytes(manifest));
    JobId job =
        admitSubmission.admit(SubmissionEvents.submissionOf(submission), submission).jobId();
    pump.until(() -> TERMINAL.contains(statusOf(job)));
    return job;
  }

  private static byte[] bseSample() {
    try (InputStream in =
        ReadmitStoredJobsIT.class.getResourceAsStream("/fixtures/bse/BSE_fgroup01012026.csv")) {
      return Objects.requireNonNull(in, "Missing bhavcopy sample").readAllBytes();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Runs a whole batch inside a four-minute budget and returns its counts; it must finish. */
  private ReadmissionCounts countsOf(
      ReprocessDataset dataset, ReprocessLabel label, @Nullable OrderingGroup afterGroup) {
    ReadmissionBatch batch = run(dataset, label, afterGroup);
    assertThat(batch.done()).as("done").isTrue();
    return batch.counts();
  }

  private ReadmissionBatch run(
      ReprocessDataset dataset, ReprocessLabel label, @Nullable OrderingGroup afterGroup) {
    return readmitStoredJobs.readmit(
        dataset, label, afterGroup, Instant.now().plus(Duration.ofMinutes(4)));
  }

  /** Stores a job row directly, as completed or queued runs of any dataset would leave it. */
  private UUID storedJob(
      String runId, String dataset, String group, String status, String sourceVersion) {
    String tradeDate = group.substring("trade-date:".length());
    Map<String, Object> event = SubmissionEvents.bse(runId, tradeDate);
    event.put("dataschema", dataset);
    UUID id = UUID.randomUUID();
    jdbc.sql(
            """
            INSERT INTO data_processing.ingestion_requests
              (id, idempotency_key, payload_hash, dataset_urn, subject, ordering_group,
               event_source, event_id, run_id, inputs, manifest_bucket, manifest_key,
               dataset_fingerprint, submission_event, source_contract_id,
               source_contract_version, source_contract_hash, mapping_contract_id,
               mapping_contract_version, mapping_contract_hash, status, submitted_at)
            VALUES
              (:id, :runId, 'sha256:x', :dataset, :subject, :group, :source, :eventId, :runId,
               '{}'::jsonb, :bucket, :key, 'sha256:fingerprint', :event::jsonb, 'source',
               :sourceVersion, 'sha256:s', 'mapping', :sourceVersion, 'sha256:m', :status,
               now() - interval '1 day')
            """)
        .param("id", id)
        .param("runId", runId)
        .param("dataset", dataset)
        .param("subject", event.get("subject"))
        .param("group", group)
        .param("source", event.get("source"))
        .param("eventId", event.get("id"))
        .param("bucket", SOURCE_BUCKET)
        .param("key", "runs/" + runId + "/manifest.json")
        .param("event", CanonicalJson.of(event))
        .param("sourceVersion", sourceVersion)
        .param("status", status)
        .update();
    return id;
  }

  /**
   * Stores the files and manifest of a run and leaves its job as one completed under NSDL v4 a day
   * ago, before decision 0022's fields existed: nothing of it was published.
   */
  private JobId completedUnderV4(String runId, String isin) {
    JobId job = submit(runId, isin);
    SQS.purgeQueue(request -> request.queueUrl(JOBS));
    jdbc.sql(
            "UPDATE data_processing.ingestion_requests SET status = 'COMPLETED',"
                + " completed_at = now() WHERE id = :id")
        .param("id", job.value())
        .update();
    pinToV4(job);
    return job;
  }

  /** Runs the job, so its data is stored, then marks it as admitted under v4. */
  private JobId processedUnderV4(String runId, String isin) {
    JobId job = submit(runId, isin);
    pump.until(() -> TERMINAL.contains(statusOf(job)));
    pinToV4(job);
    return job;
  }

  private void pinToV4(JobId job) {
    jdbc.sql(
            "UPDATE data_processing.ingestion_requests SET source_contract_version = 'v4',"
                + " mapping_contract_version = 'v4', submitted_at = now() - interval '1 day'"
                + " WHERE id = :id")
        .param("id", job.value())
        .update();
  }

  /** Stores the run's six files and manifest and submits it; the job is queued. */
  private JobId submit(String runId, String isin) {
    Map<String, Object> submission = SubmissionEvents.nsdl(runId, isin);
    List<Map<String, Object>> listed = new ArrayList<>();
    for (String suffix : FILES) {
      byte[] content = sample(isin, suffix);
      String key = "runs/" + runId + "/raw/" + suffix + "/1/" + isin + "_" + suffix + ".json";
      put(key, content);
      Map<String, Object> file = new LinkedHashMap<>();
      file.put("job_id", suffix);
      file.put("bucket", SOURCE_BUCKET);
      file.put("key", key);
      file.put("format", "json");
      file.put("sha256", sha256(content));
      file.put("size_bytes", content.length);
      listed.add(file);
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> data = new LinkedHashMap<>((Map<String, Object>) submission.get("data"));
    data.remove("manifest");
    data.put("files", listed);
    Map<String, Object> manifest = new LinkedHashMap<>(submission);
    manifest.put("data", data);
    put("runs/" + runId + "/manifest.json", JSON.writeValueAsBytes(manifest));
    return admitSubmission.admit(SubmissionEvents.submissionOf(submission), submission).jobId();
  }

  private Map<String, Object> reprocessJobOf(JobId original) {
    return jdbc.sql(
            """
            SELECT id, event_id, run_id, manifest_key, source_contract_version,
                   mapping_contract_version, status, submission_event::text AS submission_event
            FROM data_processing.ingestion_requests WHERE idempotency_key = :key
            """)
        .param("key", LABEL.idempotencyKeyFor(original))
        .query()
        .singleRow();
  }

  private Map<String, Object> originalRow(JobId job) {
    return jdbc.sql(
            "SELECT submission_event::text AS submission_event"
                + " FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.value())
        .query()
        .singleRow();
  }

  private List<String> outboxOf(JobId job) {
    return jdbc.sql(
            "SELECT status FROM data_processing.outbox_events"
                + " WHERE destination = 'FILE_PROCESSING' AND payload ->> 'jobId' = :id")
        .param("id", job.toString())
        .query(String.class)
        .list();
  }

  private int messagesWaiting() {
    return Integer.parseInt(
        SQS.getQueueAttributes(
                request ->
                    request
                        .queueUrl(JOBS)
                        .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES))
            .attributes()
            .get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES));
  }

  private String statusOf(JobId job) {
    return jdbc.sql("SELECT status FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.value())
        .query(String.class)
        .single();
  }

  private List<String> securityName() {
    return jdbc.sql("SELECT security_name FROM securities_data.securities WHERE isin = :isin")
        .param("isin", ISIN)
        .query(String.class)
        .list();
  }

  private Map<String, Object> security() {
    return jdbc.sql("SELECT * FROM securities_data.securities WHERE isin = :isin")
        .param("isin", ISIN)
        .query()
        .singleRow();
  }

  private long jobCount() {
    return jdbc.sql("SELECT count(*) FROM data_processing.ingestion_requests")
        .query(Long.class)
        .single();
  }

  private long outboxCount() {
    return jdbc.sql(
            "SELECT count(*) FROM data_processing.outbox_events"
                + " WHERE destination = 'FILE_PROCESSING'")
        .query(Long.class)
        .single();
  }

  private static byte[] sample(String isin, String suffix) {
    String name = "/fixtures/nsdl/" + isin + "_" + suffix + ".json";
    try (InputStream in = ReadmitStoredJobsIT.class.getResourceAsStream(name)) {
      if (in == null) {
        throw new IllegalStateException("Missing sample " + name);
      }
      return in.readAllBytes();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void put(String key, byte[] content) {
    S3.putObject(request -> request.bucket(SOURCE_BUCKET).key(key), RequestBody.fromBytes(content));
  }
}
