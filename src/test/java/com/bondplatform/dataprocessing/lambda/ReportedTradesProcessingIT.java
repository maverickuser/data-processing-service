package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.AdmitSubmission;
import com.bondplatform.dataprocessing.canonical.domain.IcdmContract;
import com.bondplatform.dataprocessing.job.application.RunJob;
import com.bondplatform.dataprocessing.outbox.adapter.aws.ElasticMq;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.source.adapter.aws.S3Mock;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A reported-trades ({@code icdm}) file from submission to terminal status with the real handler
 * (I-CSV-11 end to end, U-YLD-25's log line and Dataset dimension): PostgreSQL, an S3-compatible
 * server for the manifest, source and canonical files, and an SQS-compatible job queue polled here
 * as Lambda's event source mapping would. Retries wait one second instead of a minute.
 */
@ExtendWith(OutputCaptureExtension.class)
class ReportedTradesProcessingIT extends PostgresIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String DATASET = "urn:bond-platform:dataset:bse-icdm-trades";
  private static final String SOURCE_BUCKET = "data-fetch-service-artifacts";
  private static final String CANONICAL_BUCKET = "data-processing-service-canonical";
  private static final String TRADE_DATE = "2026-10-01";
  private static final List<String> TRACKED =
      List.of("INE090A08UF5", "INE261F08EI9", "INE296A07UB9", "INE556F08KK5");
  private static final String ICDM_HEADER =
      "Security Code,Issuer Name,Coupon (%),Maturity Date,LTP,Weighted Average Price,"
          + "Weighted Average Yield,Turnover (Rs. Lakh),ISIN No.,Face Value";
  private static final String BHAVCOPY_HEADER =
      "Security_cd,sc_name,ISIN No.,Open Price,High Price,Low Price,Close Price,"
          + "Total Traded Volume,Number of Trades,Total Turnover,FACE VALUE,COUP0N (%)";
  private static final S3Client S3 = S3Mock.client();
  private static final SqsClient SQS = ElasticMq.client();
  private static final String JOBS =
      SQS.createQueue(
              request ->
                  request
                      .queueName("icdm-jobs.fifo")
                      .attributes(Map.of(QueueAttributeName.FIFO_QUEUE, "true")))
          .queueUrl();
  private static final String DETAILS =
      SQS.createQueue(request -> request.queueName("icdm-details")).queueUrl();

  @Autowired private AdmitSubmission admitSubmission;
  @Autowired private RunJob runJob;
  @Autowired private WebApplicationContext context;

  private WorkerPump pump;

  @DynamicPropertySource
  static void useTestStorageQueuesAndShortDelays(DynamicPropertyRegistry registry) {
    registry.add("data-processing.sources.endpoint", () -> S3Mock.endpoint().toString());
    registry.add("data-processing.queues.endpoint", () -> ElasticMq.endpoint().toString());
    registry.add("data-processing.queues.file-processing-url", () -> JOBS);
    registry.add("data-processing.queues.security-details-url", () -> DETAILS);
    registry.add("data-processing.worker.retry-delays", () -> "1s,1s");
  }

  @BeforeEach
  void emptyQueuesCreateBucketsAndTrackFourIsins() {
    SQS.purgeQueue(request -> request.queueUrl(JOBS));
    SQS.purgeQueue(request -> request.queueUrl(DETAILS));
    S3Mock.createBucket(S3, SOURCE_BUCKET);
    S3Mock.createBucket(S3, CANONICAL_BUCKET);
    pump = new WorkerPump(SQS, JOBS, runJob);
    TRACKED.forEach(
        isin ->
            jdbc.sql(
                    "INSERT INTO securities_data.securities (isin, created_at, updated_at)"
                        + " VALUES (:isin, now(), now())")
                .param("isin", isin)
                .update());
  }

  @AfterEach
  void removeTheInjectedFailure() {
    jdbc.sql(
            "DROP TRIGGER IF EXISTS fail_reported_trade_write"
                + " ON securities_data.security_reported_trade_summaries")
        .update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.fail_reported_trade_write()").update();
    jdbc.sql("DROP TRIGGER IF EXISTS fail_decision_write ON securities_data.security_price_bases")
        .update();
    jdbc.sql("DROP FUNCTION IF EXISTS securities_data.fail_decision_write()").update();
  }

  // I-CSV-11, U-YLD-25 (log line and Dataset dimension)
  @Test
  void realFilePublishesTrackedRowsSkipsUntrackedOnesAndCountsWithoutTheFooter(
      CapturedOutput output) throws Exception {
    JobId job = process("run_icdm_1", IcdmContract.fixture(), "BSE_icdm01102026.csv", true);

    assertThat(statusOf(job)).isEqualTo("COMPLETED");
    MockMvc http = MockMvcBuilders.webAppContextSetup(context).build();
    JsonNode counts =
        JSON.readTree(
                http.perform(get("/v1/processing-jobs/" + job.value()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("counts");
    assertThat(counts.toString())
        .isEqualTo(
            "{\"sourceRecords\":6,\"acceptedRows\":6,\"invalidRows\":0,\"supersededRows\":0}");
    assertThat(
            jdbc.sql(
                    "SELECT isin FROM securities_data.security_reported_trade_summaries"
                        + " WHERE trade_date = DATE '2026-10-01' AND exchange_name = 'BSE'"
                        + " ORDER BY isin")
                .query(String.class)
                .list())
        .containsExactlyElementsOf(TRACKED);
    assertThat(
            jdbc.sql(
                    "SELECT weighted_average_price FROM"
                        + " securities_data.security_reported_trade_summaries"
                        + " WHERE isin = 'INE090A08UF5'")
                .query(BigDecimal.class)
                .single())
        .isEqualByComparingTo("97.99");
    assertThat(count("securities_data.securities")).isEqualTo(4);
    assertThat(count("data_processing.outbox_events")).isOne();
    assertThat(
            SQS.receiveMessage(request -> request.queueUrl(DETAILS).waitTimeSeconds(1)).messages())
        .isEmpty();
    JsonNode published = JsonLines.log(output, "Reported trades published");
    assertThat(published.path("jobId").asString()).isEqualTo(job.value().toString());
    assertThat(published.path("level").asString()).isEqualTo("INFO");
    assertThat(published.path("message").asString())
        .startsWith("Reported trades published, rows=4, untracked=2, footerRecords=1, basisClean=0")
        .contains("basisRecomputedSummaries=0", "durationMs=")
        .doesNotContain("97.99", "INE090A08UF5");
    assertThat(JsonLines.metric(output, "JobOutcome"))
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.path("Dataset").asString()).isEqualTo(DATASET);
              assertThat(line.path("Outcome").asString()).isEqualTo("COMPLETED");
            });
    assertThat(JsonLines.metric(output, "RunDuration"))
        .singleElement()
        .satisfies(line -> assertThat(line.path("Dataset").asString()).isEqualTo(DATASET));
  }

  // I-CSV-11: a record after the footer makes the file malformed; only this job fails
  @Test
  void malformedFileFailsOnlyItsOwnJobAndChangesNothing() {
    byte[] footerThenRow =
        (ICDM_HEADER
                + "\r\nA1,ISSUER,7.0,01/01/2030,99,99,7,1,INE090A08UF5,1000\r\n\r\n"
                + "NOTE:-\"Trading price indicates price in per 100 basis\"\r\n"
                + "A2,ISSUER,7.0,01/01/2030,99,99,7,1,INE261F08EI9,1000\r\n")
            .getBytes(StandardCharsets.UTF_8);

    JobId failed = process("run_icdm_2", footerThenRow, "BSE_icdm01102026.csv", true);
    JobId bhavcopy = processBhavcopy("run_fgroup_2");

    assertThat(statusOf(failed)).isEqualTo("FAILED");
    assertThat(failureOf(failed)).isEqualTo("MALFORMED_CSV");
    assertThat(count("securities_data.security_reported_trade_summaries")).isZero();
    assertThat(statusOf(bhavcopy)).isEqualTo("COMPLETED");
  }

  // I-CSV-11: a missing file and a filename of another date fail their job and store nothing
  @Test
  void missingFileOrAnotherDatesFileFailsWithoutChange() {
    JobId missing = process("run_icdm_3", IcdmContract.fixture(), "BSE_icdm01102026.csv", false);
    JobId otherDate = process("run_icdm_4", IcdmContract.fixture(), "BSE_icdm02102026.csv", true);

    assertThat(statusOf(missing)).isEqualTo("FAILED");
    assertThat(failureOf(missing)).isEqualTo("SOURCE_NOT_FOUND");
    assertThat(statusOf(otherDate)).isEqualTo("FAILED");
    assertThat(failureOf(otherDate)).isEqualTo("TRADE_DATE_MISMATCH");
    assertThat(count("securities_data.security_reported_trade_summaries")).isZero();
  }

  // I-CSV-11, failure injection: the attempt rolls back and the retry stores the rows
  @Test
  void databaseFailureRollsBackAndTheRetryCompletes() {
    jdbc.sql(
            "CREATE FUNCTION securities_data.fail_reported_trade_write() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected failure'; END $$")
        .update();
    jdbc.sql(
            "CREATE TRIGGER fail_reported_trade_write BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_reported_trade_summaries FOR EACH ROW EXECUTE"
                + " FUNCTION securities_data.fail_reported_trade_write()")
        .update();
    JobId job = submit("run_icdm_5", IcdmContract.fixture(), "BSE_icdm01102026.csv", true);

    pump.until(() -> "RETRY_PENDING".equals(statusOf(job)));
    assertThat(count("securities_data.security_reported_trade_summaries")).isZero();
    removeTheInjectedFailure();
    pump.until(() -> "COMPLETED".equals(statusOf(job)));

    assertThat(count("securities_data.security_reported_trade_summaries")).isEqualTo(4);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM data_processing.processing_runs"
                        + " WHERE ingestion_request_id = :id")
                .param("id", job.value())
                .query(Long.class)
                .single())
        .isEqualTo(2);
  }

  // I-CSV-11, failure injection on security_price_bases: reported trades and decisions roll back
  // together; U-YLD-25: the review's YieldPriceBasis metric is recorded as icdm after commit
  @Test
  void decisionStoreFailureRollsBackTheReportedTradesAndTheRetryStoresBoth(CapturedOutput output) {
    jdbc.sql(
            "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                + " exchange_name, close_price, face_value, source_request_id, source_file,"
                + " source_location, created_at, updated_at) VALUES ('INE090A08UF5',"
                + " DATE '2026-09-30', 'BSE', 98, 1000, gen_random_uuid(), 'b.csv', '2', now(),"
                + " now())")
        .update();
    jdbc.sql(
            "CREATE FUNCTION securities_data.fail_decision_write() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected failure'; END $$")
        .update();
    jdbc.sql(
            "CREATE TRIGGER fail_decision_write BEFORE INSERT OR UPDATE ON"
                + " securities_data.security_price_bases FOR EACH ROW EXECUTE"
                + " FUNCTION securities_data.fail_decision_write()")
        .update();
    JobId job = submit("run_icdm_6", IcdmContract.fixture(), "BSE_icdm01102026.csv", true);

    pump.until(() -> "RETRY_PENDING".equals(statusOf(job)));
    assertThat(count("securities_data.security_reported_trade_summaries")).isZero();
    assertThat(count("securities_data.security_price_bases")).isZero();
    assertThat(count("securities_data.security_yields")).isZero();
    removeTheInjectedFailure();
    pump.until(() -> "COMPLETED".equals(statusOf(job)));

    assertThat(count("securities_data.security_reported_trade_summaries")).isEqualTo(4);
    assertThat(
            jdbc.sql("SELECT isin FROM securities_data.security_price_bases")
                .query(String.class)
                .list())
        .containsExactly("INE090A08UF5");
    assertThat(JsonLines.log(output, "Reported trades published").path("message").asString())
        .contains("basisClean=1", "basisNew=1");
    assertThat(JsonLines.metric(output, "YieldPriceBasis"))
        .anySatisfy(
            line -> {
              assertThat(line.path("Trigger").asString()).isEqualTo("icdm");
              assertThat(line.path("Basis").asString()).isEqualTo("CLEAN");
              assertThat(line.path("Source").asString()).isEqualTo("DEFAULT");
            })
        .anySatisfy(line -> assertThat(line.path("Change").asString()).isEqualTo("NEW"));
  }

  private JobId process(String runId, byte[] content, String fileName, boolean stored) {
    JobId job = submit(runId, content, fileName, stored);
    Set<String> terminal = Set.of("COMPLETED", "COMPLETED_WITH_ERRORS", "FAILED");
    pump.until(() -> terminal.contains(statusOf(job)));
    return job;
  }

  /** Stores the manifest (and the file unless told not to) and submits the run. */
  private JobId submit(String runId, byte[] content, String fileName, boolean stored) {
    return submitManifest(
        SubmissionEvents.icdm(runId, TRADE_DATE),
        "runs/" + runId + "/raw/icdm-trades/1/" + fileName,
        "icdm-trades",
        content,
        stored);
  }

  private JobId processBhavcopy(String runId) {
    byte[] content =
        (BHAVCOPY_HEADER + "\n973812,SHORT ,INE090A08UF5,100,101,99,100.5,10,2,1000,1000,8.50\n")
            .getBytes(StandardCharsets.UTF_8);
    JobId job =
        submitManifest(
            SubmissionEvents.bse(runId, TRADE_DATE),
            "runs/" + runId + "/raw/debt-bhavcopy/1/BSE_fgroup01102026.csv",
            "debt-bhavcopy",
            content,
            true);
    Set<String> terminal = Set.of("COMPLETED", "COMPLETED_WITH_ERRORS", "FAILED");
    pump.until(() -> terminal.contains(statusOf(job)));
    return job;
  }

  private JobId submitManifest(
      Map<String, Object> submission, String key, String fetchJob, byte[] content, boolean stored) {
    if (stored) {
      put(key, content);
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> data = new LinkedHashMap<>((Map<String, Object>) submission.get("data"));
    data.remove("manifest");
    Map<String, Object> file = new LinkedHashMap<>();
    file.put("job_id", fetchJob);
    file.put("bucket", SOURCE_BUCKET);
    file.put("key", key);
    file.put("format", "csv");
    file.put("sha256", sha256(content));
    file.put("size_bytes", content.length);
    data.put("files", List.of(file));
    Map<String, Object> manifest = new LinkedHashMap<>(submission);
    manifest.put("data", data);
    put("runs/" + data.get("run_id") + "/manifest.json", JSON.writeValueAsBytes(manifest));
    return admitSubmission.admit(SubmissionEvents.submissionOf(submission), submission).jobId();
  }

  private String statusOf(JobId job) {
    return jdbc.sql("SELECT status FROM data_processing.ingestion_requests WHERE id = :id")
        .param("id", job.value())
        .query(String.class)
        .single();
  }

  private String failureOf(JobId job) {
    return jdbc.sql(
            "SELECT failure_code FROM data_processing.processing_runs"
                + " WHERE ingestion_request_id = :id ORDER BY attempt_number DESC LIMIT 1")
        .param("id", job.value())
        .query(String.class)
        .single();
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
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
