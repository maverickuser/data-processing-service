package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.admission.application.ReadmissionCounts;
import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.job.application.RunJob;
import com.bondplatform.dataprocessing.outbox.adapter.aws.ElasticMq;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.source.adapter.aws.S3Mock;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case I-ADM-08, the cases of task D-3a (decision 0026 as amended by 0027): stored NSDL jobs
 * readmitted under the current contracts and run by the real worker against PostgreSQL, an
 * S3-compatible server holding the fetch service's manifests and files, and an SQS-compatible job
 * queue. The BSE end to end and the failure injections follow with the catch-up delivery.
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
  private static final String JOBS =
      SQS.createQueue(
              request ->
                  request
                      .queueName("readmit-jobs.fifo")
                      .attributes(Map.of(QueueAttributeName.FIFO_QUEUE, "true")))
          .queueUrl();
  private static final String DETAILS =
      SQS.createQueue(request -> request.queueName("readmit-details")).queueUrl();

  @Autowired private AdmitSubmission admitSubmission;
  @Autowired private ReadmitStoredJobs readmitStoredJobs;
  @Autowired private RunJob runJob;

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

  // I-ADM-08: an NSDL job completed under v4 is readmitted under v5, the worker reads the same
  // manifest and files, the manifest check passes, and the v5 fields are stored; the event is sent
  // once; a rerun with the same label admits nothing, while the job is queued and once it completed
  @Test
  void storedNsdlJobIsProcessedAgainUnderTheCurrentContracts() {
    JobId original = completedUnderV4("run_r1", ISIN);
    assertThat(securityName()).isEmpty();

    ReadmissionCounts counts = readmitStoredJobs.readmit(ReprocessDataset.NSDL, LABEL, null);

    assertThat(counts).isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    Map<String, Object> job = reprocessJobOf(original);
    JobId readmitted = new JobId((UUID) Objects.requireNonNull(job.get("id")));
    assertThat(job)
        .containsEntry("event_id", "urn:bond-platform:reprocess:bond-page-data-1:" + original)
        .containsEntry("run_id", "run_r1")
        .containsEntry("manifest_key", "runs/run_r1/manifest.json")
        .containsEntry("source_contract_version", "v5")
        .containsEntry("mapping_contract_version", "v5")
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
    assertThat(readmitStoredJobs.readmit(ReprocessDataset.NSDL, LABEL, null))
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

    ReadmissionCounts rerun = readmitStoredJobs.readmit(ReprocessDataset.NSDL, LABEL, null);

    assertThat(rerun).isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobCount()).isEqualTo(2);
    assertThat(outboxCount()).isEqualTo(2);
  }

  // I-ADM-08: a group with a newer queued live job is skipped
  @Test
  void groupWithANewerQueuedJobIsSkipped() {
    completedUnderV4("run_r1", ISIN);
    submit("run_r2", ISIN);
    long before = jobCount();

    assertThat(readmitStoredJobs.readmit(ReprocessDataset.NSDL, LABEL, null))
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

    assertThat(readmitStoredJobs.readmit(ReprocessDataset.NSDL, LABEL, null))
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

    assertThat(readmitStoredJobs.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 1, 0));
    assertThat(
            readmitStoredJobs.readmit(
                ReprocessDataset.NSDL, new ReprocessLabel("bond-page-data-2"), null))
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

    ReadmissionCounts counts = readmitStoredJobs.readmit(ReprocessDataset.BSE, LABEL, null);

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
