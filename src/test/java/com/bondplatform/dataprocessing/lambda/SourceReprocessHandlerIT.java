package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.adapter.persistence.JdbcRefetchList;
import com.bondplatform.dataprocessing.admission.application.ReadmissionTelemetry;
import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.application.ReprocessCatchUp;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.job.adapter.persistence.JdbcIngestionRequestRepository;
import com.bondplatform.dataprocessing.outbox.adapter.aws.ElasticMq;
import com.bondplatform.dataprocessing.outbox.adapter.config.DeliveringOutboxEventStore;
import com.bondplatform.dataprocessing.outbox.adapter.persistence.JdbcOutboxEventStore;
import com.bondplatform.dataprocessing.outbox.application.OutboxDispatcher;
import com.bondplatform.dataprocessing.outbox.application.QueuePublishException;
import com.bondplatform.dataprocessing.outbox.application.QueuePublisher;
import com.bondplatform.dataprocessing.outbox.domain.NewOutboxEvent;
import com.bondplatform.dataprocessing.outbox.domain.OutboxDestination;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.adapter.metrics.EmfMetrics;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.JsonNode;

/**
 * Test case I-OPS-07 (decision 0026, LLD 25.6 and 25.7): {@link SourceReprocessHandler} runs both
 * payloads logged in as {@code processing_reprocess} on one connection, as the Lambda holds it,
 * against PostgreSQL and an SQS-compatible queue, with its log lines and {@code ReadmittedJobs}.
 */
@ExtendWith(OutputCaptureExtension.class)
class SourceReprocessHandlerIT extends PostgresIntegrationTest {

  private static final String ROLE = "processing_reprocess";
  private static final String LABEL = "ops-label-7";
  private static final String BSE = "urn:bond-platform:dataset:bse-debt-trades";
  private static final SqsClient SQS = ElasticMq.client();
  private static final String JOBS =
      SQS.createQueue(
              request ->
                  request
                      .queueName("reprocess-ops.fifo")
                      .attributesWithStrings(
                          Map.of("FifoQueue", "true", "ContentBasedDeduplication", "false")))
          .queueUrl();
  private static final String DETAILS =
      SQS.createQueue(request -> request.queueName("reprocess-ops-details")).queueUrl();

  @Value("${spring.datasource.url}")
  private String databaseUrl;

  @Autowired private ContractRegistry contracts;
  @Autowired private QueuePublisher queues;
  @Autowired private JdbcOutboxEventStore masterOutbox;

  private SingleConnectionDataSource dataSource;

  @DynamicPropertySource
  static void useTestQueues(DynamicPropertyRegistry registry) {
    registry.add("data-processing.queues.endpoint", () -> ElasticMq.endpoint().toString());
    registry.add("data-processing.queues.file-processing-url", () -> JOBS);
    registry.add("data-processing.queues.security-details-url", () -> DETAILS);
  }

  @BeforeEach
  void logInAsTheRole() {
    SQS.purgeQueue(request -> request.queueUrl(JOBS));
    jdbc.sql("ALTER ROLE " + ROLE + " PASSWORD 'source-reprocess'").update();
    dataSource = new SingleConnectionDataSource(databaseUrl, ROLE, "source-reprocess", true);
  }

  @AfterEach
  void close() {
    dataSource.destroy();
  }

  // I-OPS-07: the catch-up delivers the label's pending event, then the walk admits a group
  @Test
  void reprocessDeliversTheLabelsPendingEventThenAdmitsOneGroup(CapturedOutput output) {
    UUID first = storedJob("run_a", "trade-date:2026-12-01", "COMPLETED", "run_a");
    UUID pending =
        storedJob("run_a_r", "trade-date:2026-12-01", "QUEUED", "reprocess:" + LABEL + ":" + first);
    pendingEvent(pending, "trade-date:2026-12-01");
    UUID second = storedJob("run_b", "trade-date:2026-12-02", "COMPLETED", "run_b");

    Map<String, Object> answer =
        handler(queues).handleRequest(reprocess(), new FixedLambdaContext());

    assertThat(answer)
        .containsEntry("done", true)
        .containsEntry("stopReason", null)
        .containsEntry("admitted", 1)
        .containsEntry("skipped", 1)
        .containsEntry("delivered", 1)
        .containsEntry("unsent", 0);
    JsonNode readmitted = JsonLines.log(output, "Stored job readmitted");
    assertThat(readmitted.path("level").asString()).isEqualTo("INFO");
    assertThat(readmitted.path("jobId").asString())
        .isEqualTo(jobWithKey("reprocess:" + LABEL + ":" + second).toString());
    assertThat(readmitted.path("message").asString())
        .isEqualTo(
            "Stored job readmitted, originalJobId=" + second + ", dataset=BSE, outcome=ADMITTED");
    JsonNode batch = JsonLines.log(output, "Reprocess batch");
    assertThat(batch.path("message").asString())
        .startsWith(
            "Reprocess batch, mode=reprocessSources, dataset=BSE, admitted=1, alreadyAdmitted=0,"
                + " previouslyFailed=0, skipped=1, unsent=0, delivered=1, done=true,"
                + " stopReason=null, durationMs=");
    List<JsonNode> metric = JsonLines.metric(output, "ReadmittedJobs");
    assertThat(metric).hasSize(2);
    assertThat(metric.get(0).path("Dataset").asString()).isEqualTo(BSE);
    assertThat(metric.get(0).path("Outcome").asString()).isEqualTo("SKIPPED");
    assertThat(metric.get(1).path("Outcome").asString()).isEqualTo("ADMITTED");
    assertThat(output.getOut()).doesNotContain(LABEL, "reprocess:");
  }

  // I-OPS-07: a refused send after a commit warns with the job and ends SEND_FAILED
  @Test
  void refusedSendWarnsWithTheJob(CapturedOutput output) {
    UUID original = storedJob("run_a", "trade-date:2026-12-01", "COMPLETED", "run_a");
    QueuePublisher refusing =
        event -> {
          throw new QueuePublishException("queue down", new IllegalStateException());
        };

    Map<String, Object> answer =
        handler(refusing).handleRequest(reprocess(), new FixedLambdaContext());

    assertThat(answer).containsEntry("stopReason", "SEND_FAILED").containsEntry("unsent", 1);
    JsonNode warning = JsonLines.log(output, "Reprocess event not sent");
    assertThat(warning.path("level").asString()).isEqualTo("WARN");
    assertThat(warning.path("jobId").asString())
        .isEqualTo(jobWithKey("reprocess:" + LABEL + ":" + original).toString());
    assertThat(output.getOut()).doesNotContain(LABEL);
  }

  // I-OPS-07: listRefetch with the role's privileges alone
  @Test
  void listRefetchRunsAsTheRole(CapturedOutput output) {
    security("INE000000A01", "A bond", "Banks");
    security("INE000000B01", null, null);
    security("INE000000C01", "Old bond", "Banks");
    summary("INE000000A01", "2026-12-18");
    summary("INE000000B01", "2026-12-18");
    summary("INE000000C01", "2025-12-18");
    security("INE000000D01", "Current bond", "Banks");
    summary("INE000000D01", "2026-12-17");
    UUID current = storedJob("run_d", "trade-date:2026-12-17", "COMPLETED", "run_d");
    jdbc.sql(
            "UPDATE data_processing.ingestion_requests SET dataset_urn = :nsdl,"
                + " ordering_group = 'isin:INE000000D01', source_contract_id ="
                + " 'nsdl-security-json', source_contract_version = 'v6' WHERE id = :id")
        .param("nsdl", "urn:bond-platform:dataset:nsdl-security")
        .param("id", current)
        .update();

    Map<String, Object> answer =
        handler(queues)
            .handleRequest(
                Map.of("listRefetch", nullMember("afterIsin")), new FixedLambdaContext());

    assertThat(answer)
        .containsEntry("done", true)
        .containsEntry("nextIsin", null)
        .containsEntry("isins", List.of("INE000000A01", "INE000000B01"));
    assertThat(JsonLines.log(output, "Reprocess batch").path("message").asString())
        .startsWith("Reprocess batch, mode=listRefetch, isins=2, done=true, durationMs=");
  }

  private SourceReprocessHandler handler(QueuePublisher publisher) {
    NamedParameterJdbcTemplate roleJdbc = new NamedParameterJdbcTemplate(dataSource);
    DataSourceTransactionManager manager = new DataSourceTransactionManager(dataSource);
    JdbcIngestionRequestRepository requests = new JdbcIngestionRequestRepository(roleJdbc);
    JdbcOutboxEventStore outbox = new JdbcOutboxEventStore(roleJdbc);
    Clock clock = Clock.systemUTC();
    OutboxDispatcher dispatcher = new OutboxDispatcher(outbox, publisher, clock);
    ReadmissionTelemetry telemetry = new ReadmissionTelemetry(new EmfMetrics(clock));
    TransactionTemplate readCommitted = new TransactionTemplate(manager);
    readCommitted.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    ReadmitStoredJobs readmit =
        new ReadmitStoredJobs(
            contracts,
            requests,
            new DeliveringOutboxEventStore(outbox, dispatcher),
            outbox,
            new ReprocessCatchUp(requests, outbox, dispatcher, telemetry, clock),
            telemetry,
            readCommitted,
            clock,
            UUID::randomUUID);
    return new SourceReprocessHandler(
        readmit, new JdbcRefetchList(roleJdbc, manager, contracts), clock);
  }

  private static Map<String, Object> reprocess() {
    Map<String, Object> inner = nullMember("afterGroup");
    inner.put("dataset", "BSE");
    inner.put("label", LABEL);
    return Map.of("reprocessSources", inner);
  }

  private static Map<String, Object> nullMember(String name) {
    Map<String, Object> inner = new HashMap<>();
    inner.put(name, null);
    return inner;
  }

  /** Stores a BSE job row directly, as a completed v2 run or a queued reprocess job leaves it. */
  private UUID storedJob(String runId, String group, String status, String key) {
    Map<String, Object> event =
        SubmissionEvents.bse(runId, group.substring("trade-date:".length()));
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
              (:id, :key, 'sha256:x', :dataset, :subject, :group, :source, :eventId, :runId,
               '{}'::jsonb, 'bucket', :manifest, 'sha256:fingerprint', :event::jsonb,
               'bse-debt-bhavcopy-csv', 'v2', 'sha256:s', 'bse-debt-bhavcopy-mapping', 'v2',
               'sha256:m', :status, now() - interval '1 day')
            """)
        .param("id", id)
        .param("key", key)
        .param("dataset", BSE)
        .param("subject", event.get("subject"))
        .param("group", group)
        .param("source", event.get("source"))
        .param("eventId", key)
        .param("runId", runId)
        .param("manifest", "runs/" + runId + "/manifest.json")
        .param("event", CanonicalJson.of(event))
        .param("status", status)
        .update();
    return id;
  }

  private void pendingEvent(UUID job, String group) {
    long sequence =
        jdbc.sql(
                "SELECT acceptance_sequence FROM data_processing.ingestion_requests WHERE id = :id")
            .param("id", job)
            .query(Long.class)
            .single();
    masterOutbox.append(
        new NewOutboxEvent(
            UUID.randomUUID(),
            OutboxDestination.FILE_PROCESSING,
            group,
            sequence,
            CanonicalJson.of(Map.of("jobId", job.toString())),
            Instant.now()));
  }

  private UUID jobWithKey(String key) {
    return jdbc.sql("SELECT id FROM data_processing.ingestion_requests WHERE idempotency_key = :k")
        .param("k", key)
        .query(UUID.class)
        .single();
  }

  private void security(String isin, @Nullable String name, @Nullable String industry) {
    jdbc.sql(
            "INSERT INTO securities_data.securities (isin, security_name, industry_basic,"
                + " created_at, updated_at) VALUES (:isin, :name, :industry, now(), now())")
        .param("isin", isin)
        .param("name", name)
        .param("industry", industry)
        .update();
  }

  private void summary(String isin, String date) {
    jdbc.sql(
            "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                + " exchange_name, close_price, face_value, source_request_id, source_file,"
                + " source_location, created_at, updated_at) VALUES (:isin, :date::date, 'BSE',"
                + " 98.50, 100, :request, 'BSE.csv', '2', now(), now())")
        .param("isin", isin)
        .param("date", date)
        .param("request", UUID.randomUUID())
        .update();
  }
}
