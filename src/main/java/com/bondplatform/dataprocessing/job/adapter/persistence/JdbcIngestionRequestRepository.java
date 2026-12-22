package com.bondplatform.dataprocessing.job.adapter.persistence;

import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.domain.AcceptedRequest;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.job.domain.ManifestLocation;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredSubmission;
import com.bondplatform.dataprocessing.shared.adapter.json.StrictJsonParser;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;

/** Stores ingestion requests in {@code data_processing.ingestion_requests}. */
@Repository
public class JdbcIngestionRequestRepository implements IngestionRequestRepository {

  /** No conflict target: either unique constraint (key, or source and event ID) means "exists". */
  static final String INSERT_IF_ABSENT =
      """
      INSERT INTO data_processing.ingestion_requests
        (id, idempotency_key, payload_hash, dataset_urn, subject, ordering_group, event_source,
         event_id, run_id, inputs, manifest_bucket, manifest_key, manifest_version_id,
         dataset_fingerprint, submission_event, source_contract_id, source_contract_version,
         source_contract_hash, mapping_contract_id, mapping_contract_version,
         mapping_contract_hash, status, submitted_at)
      VALUES
        (:id, :idempotencyKey, :payloadHash, :datasetUrn, :subject, :orderingGroup, :eventSource,
         :eventId, :runId, :inputs::jsonb, :manifestBucket, :manifestKey, :manifestVersionId,
         :datasetFingerprint, :submissionEvent::jsonb, :sourceContractId, :sourceContractVersion,
         :sourceContractHash, :mappingContractId, :mappingContractVersion,
         :mappingContractHash, 'QUEUED', :submittedAt)
      ON CONFLICT DO NOTHING
      RETURNING id, idempotency_key, payload_hash, event_source, event_id, run_id, ordering_group,
        acceptance_sequence, status, submitted_at
      """;

  static final String FIND_BY_KEY_OR_EVENT =
      """
      SELECT id, idempotency_key, payload_hash, event_source, event_id, run_id, ordering_group,
        acceptance_sequence, status, submitted_at
      FROM data_processing.ingestion_requests
      WHERE idempotency_key = :idempotencyKey
         OR (event_source = :eventSource AND event_id = :eventId)
      ORDER BY acceptance_sequence
      """;

  /** Byte order, so the cursor of a resumed walk never depends on the database's collation. */
  static final String FIND_ORDERING_GROUPS =
      """
      SELECT DISTINCT ordering_group COLLATE "C" AS ordering_group
      FROM data_processing.ingestion_requests
      WHERE dataset_urn = :datasetUrn
        AND (CAST(:afterGroup AS TEXT) IS NULL OR ordering_group COLLATE "C" > :afterGroup)
      ORDER BY 1
      LIMIT :limit
      """;

  static final String FIND_LATEST_COMPLETED =
      """
      SELECT id, dataset_urn, subject, ordering_group, event_source, run_id, inputs::text AS inputs,
        manifest_bucket, manifest_key, manifest_version_id, dataset_fingerprint,
        submission_event::text AS submission_event, source_contract_id, source_contract_version,
        acceptance_sequence, submitted_at
      FROM data_processing.ingestion_requests
      WHERE ordering_group = :orderingGroup AND dataset_urn = :datasetUrn
        AND status IN ('COMPLETED', 'COMPLETED_WITH_ERRORS')
      ORDER BY acceptance_sequence DESC
      LIMIT 1
      """;

  static final String HAS_LATER_JOB_NOT_FAILED =
      """
      SELECT EXISTS (
        SELECT 1 FROM data_processing.ingestion_requests
        WHERE ordering_group = :orderingGroup AND dataset_urn = :datasetUrn
          AND acceptance_sequence > :acceptanceSequence AND status <> 'FAILED')
      """;

  /** Byte order, as the group walk's; the label's job may be done while events behind it wait. */
  static final String FIND_GROUPS_WITH_PENDING_DISPATCH =
      """
      SELECT DISTINCT e.message_group COLLATE "C" AS ordering_group
      FROM data_processing.outbox_events e
      WHERE e.status = 'PENDING' AND e.destination = 'FILE_PROCESSING'
        AND EXISTS (
          SELECT 1 FROM data_processing.ingestion_requests j
          WHERE j.ordering_group = e.message_group
            AND starts_with(j.idempotency_key, :keyPrefix))
      ORDER BY 1
      LIMIT :limit
      """;

  /** Bounds every lock wait of the transaction, so a stuck admission cannot hold others up. */
  static final String LIMIT_LOCK_WAIT = "SELECT set_config('lock_timeout', '5s', true)";

  /** PostgreSQL's SQLSTATE for a lock wait that reached {@code lock_timeout}. */
  private static final String LOCK_NOT_AVAILABLE = "55P03";

  /** A transaction-scoped advisory lock keyed by the group; released at commit or rollback. */
  static final String LOCK_ORDERING_GROUP =
      "SELECT pg_advisory_xact_lock(hashtextextended(:orderingGroup, 0))";

  private static final RowMapper<AcceptedRequest> ROW_MAPPER = JdbcIngestionRequestRepository::map;

  private final NamedParameterJdbcOperations jdbc;

  /** Creates the repository. */
  public JdbcIngestionRequestRepository(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<AcceptedRequest> insertIfAbsent(NewIngestionRequest request) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("id", request.id().value())
            .addValue("idempotencyKey", request.idempotencyKey())
            .addValue("payloadHash", request.payloadHash())
            .addValue("datasetUrn", request.dataset().value())
            .addValue("subject", request.subject())
            .addValue("orderingGroup", request.orderingGroup().value())
            .addValue("eventSource", request.eventSource())
            .addValue("eventId", request.eventId())
            .addValue("runId", request.runId())
            .addValue("inputs", request.inputsJson())
            .addValue("manifestBucket", request.manifest().bucket())
            .addValue("manifestKey", request.manifest().key())
            .addValue("manifestVersionId", request.manifest().versionId())
            .addValue("datasetFingerprint", request.datasetFingerprint())
            .addValue("submissionEvent", request.submissionEventJson())
            .addValue("sourceContractId", request.contracts().source().id())
            .addValue("sourceContractVersion", request.contracts().source().version())
            .addValue("sourceContractHash", request.contracts().sourceHash())
            .addValue("mappingContractId", request.contracts().mapping().id())
            .addValue("mappingContractVersion", request.contracts().mapping().version())
            .addValue("mappingContractHash", request.contracts().mappingHash())
            .addValue("submittedAt", request.submittedAt().atOffset(ZoneOffset.UTC));
    // The insert can wait on a row lock: the same key, submitted in another group, not yet
    // committed.
    return withLockTimeoutAsTemporary(() -> jdbc.query(INSERT_IF_ABSENT, parameters, ROW_MAPPER))
        .stream()
        .findFirst();
  }

  @Override
  public void lockOrderingGroup(OrderingGroup group) {
    MapSqlParameterSource parameters = new MapSqlParameterSource("orderingGroup", group.value());
    jdbc.query(LIMIT_LOCK_WAIT, parameters, (row, rowNumber) -> row.getString(1));
    withLockTimeoutAsTemporary(
        () -> jdbc.query(LOCK_ORDERING_GROUP, parameters, (row, rowNumber) -> row.getObject(1)));
  }

  /**
   * Runs a statement, turning a lock wait that reached {@code lock_timeout} into the temporary
   * failure it is. PostgreSQL reports it with an SQLSTATE that Spring leaves uncategorized.
   */
  private static <T> T withLockTimeoutAsTemporary(Supplier<T> statement) {
    try {
      return statement.get();
    } catch (UncategorizedSQLException e) {
      SQLException cause = e.getSQLException();
      if (cause != null && LOCK_NOT_AVAILABLE.equals(cause.getSQLState())) {
        throw new CannotAcquireLockException("A lock wait reached lock_timeout", e);
      }
      throw e;
    }
  }

  @Override
  public List<AcceptedRequest> findByIdempotencyKeyOrEvent(
      String idempotencyKey, String eventSource, String eventId) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("idempotencyKey", idempotencyKey)
            .addValue("eventSource", eventSource)
            .addValue("eventId", eventId);
    return jdbc.query(FIND_BY_KEY_OR_EVENT, parameters, ROW_MAPPER);
  }

  @Override
  public List<OrderingGroup> findOrderingGroups(
      DatasetUrn dataset, @Nullable OrderingGroup after, int limit) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("datasetUrn", dataset.value())
            .addValue("afterGroup", after == null ? null : after.value(), Types.VARCHAR)
            .addValue("limit", limit);
    return jdbc.query(
        FIND_ORDERING_GROUPS,
        parameters,
        (row, rowNumber) -> new OrderingGroup(row.getString("ordering_group")));
  }

  @Override
  public Optional<StoredSubmission> findLatestCompleted(DatasetUrn dataset, OrderingGroup group) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("datasetUrn", dataset.value())
            .addValue("orderingGroup", group.value());
    return jdbc
        .query(FIND_LATEST_COMPLETED, parameters, JdbcIngestionRequestRepository::stored)
        .stream()
        .findFirst();
  }

  @Override
  public boolean hasLaterJobNotFailed(
      DatasetUrn dataset, OrderingGroup group, long acceptanceSequence) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("datasetUrn", dataset.value())
            .addValue("orderingGroup", group.value())
            .addValue("acceptanceSequence", acceptanceSequence);
    return Boolean.TRUE.equals(
        jdbc.queryForObject(HAS_LATER_JOB_NOT_FAILED, parameters, Boolean.class));
  }

  @Override
  public List<OrderingGroup> findGroupsWithPendingDispatch(String keyPrefix, int limit) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource().addValue("keyPrefix", keyPrefix).addValue("limit", limit);
    return jdbc.query(
        FIND_GROUPS_WITH_PENDING_DISPATCH,
        parameters,
        (row, rowNumber) -> new OrderingGroup(row.getString("ordering_group")));
  }

  private static StoredSubmission stored(ResultSet row, int rowNumber) throws SQLException {
    // The event was parsed strictly when it was admitted, so failing to parse it now is a defect.
    Map<String, Object> event =
        StrictJsonParser.parse(row.getString("submission_event").getBytes(StandardCharsets.UTF_8))
            .orElseThrow(() -> new IllegalStateException("A stored submission event is not JSON"));
    return new StoredSubmission(
        new JobId(row.getObject("id", UUID.class)),
        new DatasetUrn(row.getString("dataset_urn")),
        row.getString("subject"),
        new OrderingGroup(row.getString("ordering_group")),
        row.getString("event_source"),
        row.getString("run_id"),
        row.getString("inputs"),
        new ManifestLocation(
            row.getString("manifest_bucket"),
            row.getString("manifest_key"),
            row.getString("manifest_version_id")),
        row.getString("dataset_fingerprint"),
        event,
        new ContractId(
            row.getString("source_contract_id"), row.getString("source_contract_version")),
        row.getLong("acceptance_sequence"),
        row.getObject("submitted_at", OffsetDateTime.class).toInstant());
  }

  private static AcceptedRequest map(ResultSet row, int rowNumber) throws SQLException {
    return new AcceptedRequest(
        new JobId(row.getObject("id", UUID.class)),
        row.getString("idempotency_key"),
        row.getString("payload_hash"),
        row.getString("event_source"),
        row.getString("event_id"),
        row.getString("run_id"),
        new OrderingGroup(row.getString("ordering_group")),
        row.getLong("acceptance_sequence"),
        JobStatus.valueOf(row.getString("status")),
        row.getObject("submitted_at", OffsetDateTime.class).toInstant());
  }
}
