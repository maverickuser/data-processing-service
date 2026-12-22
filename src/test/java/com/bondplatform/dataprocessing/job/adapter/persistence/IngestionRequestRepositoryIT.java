package com.bondplatform.dataprocessing.job.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.domain.AcceptedRequest;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.job.domain.ManifestLocation;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredSubmission;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The ingestion-request repository against PostgreSQL. */
class IngestionRequestRepositoryIT extends PostgresIntegrationTest {

  private static final String SOURCE = "urn:bond-platform:service:data-fetch-service";
  private static final DatasetUrn NSDL = new DatasetUrn("urn:bond-platform:dataset:nsdl-security");
  private static final DatasetUrn BSE = new DatasetUrn("urn:bond-platform:dataset:bse-debt-trades");
  private static final DatasetUrn ICDM =
      new DatasetUrn("urn:bond-platform:dataset:bse-icdm-trades");

  @Autowired private IngestionRequestRepository requests;

  @Test
  void storesEveryColumnAndReturnsTheQueuedRequest() {
    UUID id = UUID.randomUUID();

    Optional<AcceptedRequest> stored =
        requests.insertIfAbsent(IngestionRequests.nsdl(id, "run_202", "event-202"));

    assertThat(stored).isPresent();
    AcceptedRequest request = stored.orElseThrow();
    assertThat(request.id().value()).isEqualTo(id);
    assertThat(request.idempotencyKey()).isEqualTo("run_202");
    assertThat(request.payloadHash()).isEqualTo("sha256:payload-run_202");
    assertThat(request.eventSource()).isEqualTo(SOURCE);
    assertThat(request.eventId()).isEqualTo("event-202");
    assertThat(request.runId()).isEqualTo("run_202");
    assertThat(request.orderingGroup().value()).isEqualTo("isin:INE121A07QY9");
    assertThat(request.acceptanceSequence()).isPositive();
    assertThat(request.status()).isEqualTo(JobStatus.QUEUED);
    assertThat(request.submittedAt()).isEqualTo(IngestionRequests.SUBMITTED_AT);

    Map<String, Object> row =
        jdbc.sql(
                """
                SELECT dataset_urn, subject, inputs::text AS inputs, manifest_bucket, manifest_key,
                  manifest_version_id, dataset_fingerprint, submission_event ->> 'id' AS event,
                  source_contract_id, source_contract_version, source_contract_hash,
                  mapping_contract_id, mapping_contract_version, mapping_contract_hash,
                  attempt_count, error_count
                FROM data_processing.ingestion_requests
                """)
            .query()
            .singleRow();
    assertThat(row)
        .containsEntry("dataset_urn", "urn:bond-platform:dataset:nsdl-security")
        .containsEntry("subject", "isin/INE121A07QY9")
        .containsEntry("inputs", "{\"isin_code\": \"INE121A07QY9\"}")
        .containsEntry("manifest_bucket", "data-fetch-service-artifacts")
        .containsEntry("manifest_key", "runs/run_202/manifest.json")
        .containsEntry("manifest_version_id", null)
        .containsEntry("dataset_fingerprint", "sha256:fingerprint")
        .containsEntry("event", "event-202")
        .containsEntry("source_contract_id", "nsdl-security-json")
        .containsEntry("source_contract_version", "v1")
        .containsEntry("source_contract_hash", "sha256:source")
        .containsEntry("mapping_contract_id", "nsdl-security-mapping")
        .containsEntry("mapping_contract_version", "v2")
        .containsEntry("mapping_contract_hash", "sha256:mapping")
        .containsEntry("attempt_count", 0)
        .containsEntry("error_count", 0);
  }

  @Test
  void laterRequestsHaveLargerAcceptanceSequence() {
    AcceptedRequest first = insert("run_1", "event-1");
    AcceptedRequest second = insert("run_2", "event-2");

    assertThat(second.acceptanceSequence()).isGreaterThan(first.acceptanceSequence());
  }

  @Test
  void sameIdempotencyKeyIsNotStoredTwice() {
    insert("run_1", "event-1");

    assertThat(requests.insertIfAbsent(request("run_1", "event-other"))).isEmpty();
    assertThat(count()).isEqualTo(1);
  }

  @Test
  void sameEventIdentityIsNotStoredTwice() {
    insert("run_1", "event-1");

    assertThat(requests.insertIfAbsent(request("run_other", "event-1"))).isEmpty();
    assertThat(count()).isEqualTo(1);
  }

  @Test
  void findsNothingOneOrTwoRequestsByKeyOrEvent() {
    AcceptedRequest first = insert("run_1", "event-1");
    AcceptedRequest second = insert("run_2", "event-2");

    assertThat(requests.findByIdempotencyKeyOrEvent("run_9", SOURCE, "event-9")).isEmpty();
    assertThat(requests.findByIdempotencyKeyOrEvent("run_1", SOURCE, "event-1"))
        .containsExactly(first);
    assertThat(requests.findByIdempotencyKeyOrEvent("run_1", SOURCE, "event-2"))
        .containsExactly(first, second);
    assertThat(requests.findByIdempotencyKeyOrEvent("run_9", "other-source", "event-1")).isEmpty();
  }

  // I-ADM-08 (LLD 25.2 as amended by decision 0027): the readmission reads, each limited to the
  // selected dataset
  @Test
  void listsTheDatasetsOrderingGroupsInByteOrderAfterTheCursor() {
    job("k1", NSDL, "isin:b", "COMPLETED");
    job("k2", NSDL, "isin:B", "FAILED");
    job("k3", NSDL, "isin:a", "QUEUED");
    job("k4", NSDL, "isin:a", "COMPLETED");
    job("k5", NSDL, "isin:c", "COMPLETED");
    job("k6", ICDM, "trade-date:2026-12-01", "COMPLETED");

    assertThat(requests.findOrderingGroups(NSDL, null, 10))
        .extracting(OrderingGroup::value)
        .containsExactly("isin:B", "isin:a", "isin:b", "isin:c");
    // A linguistic collation orders these groups otherwise, so the case tells byte order apart.
    assertThat(
            jdbc.sql(
                    "SELECT g FROM (SELECT DISTINCT ordering_group AS g"
                        + " FROM data_processing.ingestion_requests WHERE dataset_urn = :dataset)"
                        + " AS groups ORDER BY g COLLATE \"en-US-x-icu\"")
                .param("dataset", NSDL.value())
                .query(String.class)
                .list())
        .containsExactly("isin:a", "isin:b", "isin:B", "isin:c");
    assertThat(requests.findOrderingGroups(NSDL, new OrderingGroup("isin:a"), 1))
        .extracting(OrderingGroup::value)
        .containsExactly("isin:b");
    assertThat(requests.findOrderingGroups(NSDL, new OrderingGroup("isin:c"), 10)).isEmpty();
    assertThat(requests.findOrderingGroups(BSE, null, 10)).isEmpty();
  }

  @Test
  void readsTheLatestCompletedJobOfTheDatasetOnly() {
    job("k1", NSDL, "trade-date:2026-12-01", "COMPLETED");
    final UUID latest = job("k2", NSDL, "trade-date:2026-12-01", "COMPLETED_WITH_ERRORS");
    job("k3", NSDL, "trade-date:2026-12-01", "QUEUED");
    job("k4", NSDL, "trade-date:2026-12-01", "FAILED");
    job("k5", ICDM, "trade-date:2026-12-01", "COMPLETED");
    OrderingGroup group = new OrderingGroup("trade-date:2026-12-01");

    StoredSubmission candidate = requests.findLatestCompleted(NSDL, group).orElseThrow();

    assertThat(candidate.id().value()).isEqualTo(latest);
    assertThat(candidate.dataset()).isEqualTo(NSDL);
    assertThat(candidate.subject()).isEqualTo("isin/INE121A07QY9");
    assertThat(candidate.orderingGroup()).isEqualTo(group);
    assertThat(candidate.eventSource()).isEqualTo(SOURCE);
    assertThat(candidate.runId()).isEqualTo("k2");
    assertThat(candidate.inputsJson()).isEqualTo("{\"isin_code\": \"INE121A07QY9\"}");
    assertThat(candidate.manifest())
        .isEqualTo(
            new ManifestLocation(
                "data-fetch-service-artifacts", "runs/run_202/manifest.json", null));
    assertThat(candidate.datasetFingerprint()).isEqualTo("sha256:fingerprint");
    assertThat(candidate.submissionEvent())
        .containsEntry("id", "event-k2")
        .containsEntry("specversion", "1.0")
        .containsEntry("data", Map.of("event_type", "nsdl-bond-data", "event_id", "evt_k2"));
    assertThat(candidate.sourceContract()).isEqualTo(new ContractId("nsdl-security-json", "v1"));
    assertThat(candidate.submittedAt()).isEqualTo(IngestionRequests.SUBMITTED_AT);
    assertThat(requests.findLatestCompleted(ICDM, group).orElseThrow().runId()).isEqualTo("k5");
    assertThat(requests.findLatestCompleted(BSE, group)).isEmpty();
  }

  @Test
  void laterJobBlocksOnlyWhenItIsOfTheDatasetAndHasNotFailed() {
    job("k1", NSDL, "isin:a", "COMPLETED");
    final long candidate = sequenceOf("k1");
    final OrderingGroup group = new OrderingGroup("isin:a");
    job("k2", ICDM, "isin:a", "QUEUED");
    job("k3", NSDL, "isin:a", "FAILED");
    job("k4", NSDL, "isin:other", "QUEUED");

    assertThat(requests.hasLaterJobNotFailed(NSDL, group, candidate)).isFalse();

    job("k5", NSDL, "isin:a", "RETRY_PENDING");

    assertThat(requests.hasLaterJobNotFailed(NSDL, group, candidate)).isTrue();
    assertThat(requests.hasLaterJobNotFailed(NSDL, group, sequenceOf("k5"))).isFalse();
  }

  // I-ADM-08 (LLD 25.3): the catch-up finds the groups holding a pending FILE_PROCESSING event of
  // a job with the label's key, in byte order
  @Test
  void findsGroupsWithAPendingDispatchOfTheLabelOnly() {
    dispatch(job("reprocess:l1:x1", NSDL, "isin:b", "QUEUED"), "isin:b", "FILE_PROCESSING", false);
    dispatch(job("reprocess:l1:x2", NSDL, "isin:B", "QUEUED"), "isin:B", "FILE_PROCESSING", false);
    dispatch(job("reprocess:l1:x3", NSDL, "isin:a", "QUEUED"), "isin:a", "FILE_PROCESSING", true);
    dispatch(job("reprocess:l1:x4", NSDL, "isin:c", "QUEUED"), "isin:c", "SECURITY_DETAILS", false);
    dispatch(job("reprocess:l10:x5", NSDL, "isin:d", "QUEUED"), "isin:d", "FILE_PROCESSING", false);
    dispatch(job("run_6", NSDL, "isin:e", "QUEUED"), "isin:e", "FILE_PROCESSING", false);
    dispatch(job("reprocess:l1:x7", NSDL, "isin:b", "QUEUED"), "isin:b", "FILE_PROCESSING", false);
    // The label's event already sent, a live event behind it still pending: the group is found.
    dispatch(job("reprocess:l1:x8", NSDL, "isin:f", "QUEUED"), "isin:f", "FILE_PROCESSING", true);
    dispatch(job("run_9", NSDL, "isin:f", "QUEUED"), "isin:f", "FILE_PROCESSING", false);

    assertThat(requests.findGroupsWithPendingDispatch("reprocess:l1:", 10))
        .extracting(OrderingGroup::value)
        .containsExactly("isin:B", "isin:b", "isin:f");
    assertThat(requests.findGroupsWithPendingDispatch("reprocess:l1:", 1))
        .extracting(OrderingGroup::value)
        .containsExactly("isin:B");
  }

  /** Records a dispatch event for the job in the group, pending or delivered. */
  private void dispatch(UUID job, String group, String destination, boolean delivered) {
    jdbc.sql(
            """
            INSERT INTO data_processing.outbox_events
              (id, destination, message_group, ordering_key, payload, status, next_attempt_at,
               created_at, delivered_at)
            VALUES (:id, :destination, :group, 1, CAST(:payload AS jsonb), :status, now(), now(),
              CASE WHEN :delivered THEN now() END)
            """)
        .param("id", UUID.randomUUID())
        .param("destination", destination)
        .param("group", group)
        .param("payload", "{\"jobId\":\"" + job + "\"}")
        .param("status", delivered ? "DELIVERED" : "PENDING")
        .param("delivered", delivered)
        .update();
  }

  /** Stores a job of the dataset in the group with the given status; returns its ID. */
  private UUID job(String key, DatasetUrn dataset, String group, String status) {
    UUID id = insert(key, "event-" + key).id().value();
    jdbc.sql(
            "UPDATE data_processing.ingestion_requests SET dataset_urn = :dataset,"
                + " ordering_group = :group, status = :status WHERE id = :id")
        .param("dataset", dataset.value())
        .param("group", group)
        .param("status", status)
        .param("id", id)
        .update();
    return id;
  }

  private long sequenceOf(String key) {
    return jdbc.sql(
            "SELECT acceptance_sequence FROM data_processing.ingestion_requests"
                + " WHERE idempotency_key = :key")
        .param("key", key)
        .query(Long.class)
        .single();
  }

  private AcceptedRequest insert(String idempotencyKey, String eventId) {
    return requests.insertIfAbsent(request(idempotencyKey, eventId)).orElseThrow();
  }

  private static NewIngestionRequest request(String idempotencyKey, String eventId) {
    return IngestionRequests.nsdl(UUID.randomUUID(), idempotencyKey, eventId);
  }

  private long count() {
    return jdbc.sql("SELECT count(*) FROM data_processing.ingestion_requests")
        .query(Long.class)
        .single();
  }
}
