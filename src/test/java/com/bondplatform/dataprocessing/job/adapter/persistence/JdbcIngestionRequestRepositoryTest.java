package com.bondplatform.dataprocessing.job.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.job.domain.AcceptedRequest;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.job.domain.ManifestLocation;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredSubmission;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Checks what the repository sends to JDBC and how it reads a row. Whether the SQL does what it
 * should is proven against PostgreSQL in {@code IngestionRequestRepositoryIT}.
 */
class JdbcIngestionRequestRepositoryTest {

  private static final UUID ID = UUID.fromString("0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10");
  private static final AcceptedRequest STORED =
      new AcceptedRequest(
          new JobId(ID),
          "run_202",
          "sha256:payload-run_202",
          "urn:bond-platform:service:data-fetch-service",
          "urn:bond-platform:submission:run_202",
          "run_202",
          new OrderingGroup("isin:INE121A07QY9"),
          7,
          JobStatus.QUEUED,
          IngestionRequests.SUBMITTED_AT);

  private static final DatasetUrn NSDL = new DatasetUrn("urn:bond-platform:dataset:nsdl-security");
  private static final DatasetUrn BSE = new DatasetUrn("urn:bond-platform:dataset:bse-debt-trades");

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final JdbcIngestionRequestRepository repository =
      new JdbcIngestionRequestRepository(jdbc);

  @Test
  void bindsEveryColumnWhenInserting() {
    queryReturns(List.of(STORED));

    repository.insertIfAbsent(
        IngestionRequests.nsdl(ID, "run_202", "urn:bond-platform:submission:run_202"));

    SqlParameterSource bound = boundTo(JdbcIngestionRequestRepository.INSERT_IF_ABSENT);
    assertThat(bound.getValue("id")).isEqualTo(ID);
    assertThat(bound.getValue("idempotencyKey")).isEqualTo("run_202");
    assertThat(bound.getValue("payloadHash")).isEqualTo("sha256:payload-run_202");
    assertThat(bound.getValue("datasetUrn")).isEqualTo("urn:bond-platform:dataset:nsdl-security");
    assertThat(bound.getValue("subject")).isEqualTo("isin/INE121A07QY9");
    assertThat(bound.getValue("orderingGroup")).isEqualTo("isin:INE121A07QY9");
    assertThat(bound.getValue("eventSource"))
        .isEqualTo("urn:bond-platform:service:data-fetch-service");
    assertThat(bound.getValue("eventId")).isEqualTo("urn:bond-platform:submission:run_202");
    assertThat(bound.getValue("runId")).isEqualTo("run_202");
    assertThat(bound.getValue("inputs")).isEqualTo("{\"isin_code\": \"INE121A07QY9\"}");
    assertThat(bound.getValue("manifestBucket")).isEqualTo("data-fetch-service-artifacts");
    assertThat(bound.getValue("manifestKey")).isEqualTo("runs/run_202/manifest.json");
    assertThat(bound.hasValue("manifestVersionId")).isTrue();
    assertThat(bound.getValue("manifestVersionId")).isNull();
    assertThat(bound.getValue("datasetFingerprint")).isEqualTo("sha256:fingerprint");
    assertThat(bound.getValue("submissionEvent")).asString().contains("specversion");
    assertThat(bound.getValue("sourceContractId")).isEqualTo("nsdl-security-json");
    assertThat(bound.getValue("sourceContractVersion")).isEqualTo("v1");
    assertThat(bound.getValue("sourceContractHash")).isEqualTo("sha256:source");
    assertThat(bound.getValue("mappingContractId")).isEqualTo("nsdl-security-mapping");
    assertThat(bound.getValue("mappingContractVersion")).isEqualTo("v2");
    assertThat(bound.getValue("mappingContractHash")).isEqualTo("sha256:mapping");
    assertThat(bound.getValue("submittedAt"))
        .isEqualTo(IngestionRequests.SUBMITTED_AT.atOffset(ZoneOffset.UTC));
  }

  @Test
  void insertReturnsTheStoredRequestOrEmptyWhenOneExisted() {
    queryReturns(List.of(STORED));
    assertThat(repository.insertIfAbsent(IngestionRequests.nsdl(ID, "run_202", "event")))
        .contains(STORED);

    queryReturns(List.of());
    assertThat(repository.insertIfAbsent(IngestionRequests.nsdl(ID, "run_202", "event"))).isEmpty();
  }

  @Test
  void locksTheOrderingGroupUntilTheTransactionEnds() {
    repository.lockOrderingGroup(new OrderingGroup("isin:INE121A07QY9"));

    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.LOCK_ORDERING_GROUP),
            parameters.capture(),
            any(RowMapper.class));
    assertThat(parameters.getValue().getValue("orderingGroup")).isEqualTo("isin:INE121A07QY9");
    assertThat(JdbcIngestionRequestRepository.LOCK_ORDERING_GROUP)
        .contains("pg_advisory_xact_lock", ":orderingGroup");
  }

  @Test
  void limitsLockWaitsBeforeTakingTheLock() {
    repository.lockOrderingGroup(new OrderingGroup("isin:INE121A07QY9"));

    InOrder order = inOrder(jdbc);
    order
        .verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.LIMIT_LOCK_WAIT),
            any(SqlParameterSource.class),
            any(RowMapper.class));
    order
        .verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.LOCK_ORDERING_GROUP),
            any(SqlParameterSource.class),
            any(RowMapper.class));
    assertThat(JdbcIngestionRequestRepository.LIMIT_LOCK_WAIT)
        .contains("set_config('lock_timeout'", "true");
  }

  @Test
  void lockWaitThatTimesOutIsTemporaryFailure() {
    lockFailsWith(new SQLException("canceling statement due to lock timeout", "55P03"));

    assertThatThrownBy(() -> repository.lockOrderingGroup(new OrderingGroup("isin:INE121A07QY9")))
        .isInstanceOf(CannotAcquireLockException.class)
        .hasMessageContaining("lock_timeout");
  }

  @Test
  void otherLockFailureIsPassedOnUnchanged() {
    UncategorizedSQLException failure =
        lockFailsWith(new SQLException("out of shared memory", "53200"));

    assertThatThrownBy(() -> repository.lockOrderingGroup(new OrderingGroup("isin:INE121A07QY9")))
        .isSameAs(failure);
  }

  @Test
  void insertThatWaitedTooLongForRowLockIsTemporaryFailure() {
    when(jdbc.query(
            eq(JdbcIngestionRequestRepository.INSERT_IF_ABSENT),
            any(SqlParameterSource.class),
            anyRowMapper()))
        .thenThrow(
            new UncategorizedSQLException(
                "insert", "INSERT", new SQLException("lock timeout", "55P03")));

    assertThatThrownBy(
            () -> repository.insertIfAbsent(IngestionRequests.nsdl(ID, "run_202", "event")))
        .isInstanceOf(CannotAcquireLockException.class);
  }

  private UncategorizedSQLException lockFailsWith(SQLException cause) {
    UncategorizedSQLException failure = new UncategorizedSQLException("lock", "SELECT", cause);
    when(jdbc.query(
            eq(JdbcIngestionRequestRepository.LOCK_ORDERING_GROUP),
            any(SqlParameterSource.class),
            any(RowMapper.class)))
        .thenThrow(failure);
    return failure;
  }

  @Test
  void findsByKeyOrEventIdentity() {
    queryReturns(List.of(STORED));

    List<AcceptedRequest> found =
        repository.findByIdempotencyKeyOrEvent("run_202", "source", "event-1");

    SqlParameterSource bound = boundTo(JdbcIngestionRequestRepository.FIND_BY_KEY_OR_EVENT);
    assertThat(found).containsExactly(STORED);
    assertThat(bound.getValue("idempotencyKey")).isEqualTo("run_202");
    assertThat(bound.getValue("eventSource")).isEqualTo("source");
    assertThat(bound.getValue("eventId")).isEqualTo("event-1");
  }

  @Test
  void readsEveryColumnOfRow() throws SQLException {
    queryReturns(List.of());
    repository.findByIdempotencyKeyOrEvent("run_202", "source", "event-1");
    ResultSet row = mock(ResultSet.class);
    when(row.getObject("id", UUID.class)).thenReturn(ID);
    when(row.getString("idempotency_key")).thenReturn("run_202");
    when(row.getString("payload_hash")).thenReturn("sha256:payload-run_202");
    when(row.getString("event_source")).thenReturn("urn:bond-platform:service:data-fetch-service");
    when(row.getString("event_id")).thenReturn("urn:bond-platform:submission:run_202");
    when(row.getString("run_id")).thenReturn("run_202");
    when(row.getString("ordering_group")).thenReturn("isin:INE121A07QY9");
    when(row.getLong("acceptance_sequence")).thenReturn(7L);
    when(row.getString("status")).thenReturn("QUEUED");
    when(row.getObject("submitted_at", OffsetDateTime.class))
        .thenReturn(IngestionRequests.SUBMITTED_AT.atOffset(ZoneOffset.ofHoursMinutes(5, 30)));

    assertThat(capturedRowMapper().mapRow(row, 0)).isEqualTo(STORED);
  }

  @Test
  void statementsTreatEitherUniqueIdentityAsExisting() {
    assertThat(JdbcIngestionRequestRepository.INSERT_IF_ABSENT)
        .contains("data_processing.ingestion_requests", "'QUEUED'", "ON CONFLICT DO NOTHING")
        .contains("RETURNING");
    assertThat(JdbcIngestionRequestRepository.FIND_BY_KEY_OR_EVENT)
        .contains("idempotency_key = :idempotencyKey")
        .contains("event_source = :eventSource AND event_id = :eventId");
  }

  // U-ADM-05: the readmission reads (LLD 25.2), each limited to the selected dataset
  @Test
  void findsTheDatasetsOrderingGroupsAfterTheCursorInByteOrder() throws SQLException {
    when(jdbc.query(
            eq(JdbcIngestionRequestRepository.FIND_ORDERING_GROUPS),
            any(SqlParameterSource.class),
            anyGroupMapper()))
        .thenReturn(List.of(new OrderingGroup("isin:B")));

    List<OrderingGroup> groups =
        repository.findOrderingGroups(NSDL, new OrderingGroup("isin:A"), 100);

    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    ArgumentCaptor<RowMapper<OrderingGroup>> mapper = groupMapperCaptor();
    verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.FIND_ORDERING_GROUPS),
            parameters.capture(),
            mapper.capture());
    assertThat(groups).containsExactly(new OrderingGroup("isin:B"));
    assertThat(parameters.getValue().getValue("datasetUrn")).isEqualTo(NSDL.value());
    assertThat(parameters.getValue().getValue("afterGroup")).isEqualTo("isin:A");
    assertThat(parameters.getValue().getValue("limit")).isEqualTo(100);
    ResultSet row = mock(ResultSet.class);
    when(row.getString("ordering_group")).thenReturn("isin:C");
    assertThat(mapper.getValue().mapRow(row, 0)).isEqualTo(new OrderingGroup("isin:C"));
    assertThat(JdbcIngestionRequestRepository.FIND_ORDERING_GROUPS)
        .contains("dataset_urn = :datasetUrn", "ordering_group COLLATE \"C\" > :afterGroup")
        .contains("LIMIT :limit");
    // Byte order for the sort too: ORDER BY 1 sorts the selected expression, which carries the
    // collation, so the cursor comparison and the order can never disagree.
    assertThat(JdbcIngestionRequestRepository.FIND_ORDERING_GROUPS)
        .contains("SELECT DISTINCT ordering_group COLLATE \"C\" AS ordering_group")
        .containsPattern("ORDER BY 1\\s+LIMIT");
  }

  // LLD 25.3: the groups holding a pending dispatch event of a job with the label's key
  @Test
  void findsGroupsWithPendingDispatchOfTheLabelInByteOrder() throws SQLException {
    when(jdbc.query(
            eq(JdbcIngestionRequestRepository.FIND_GROUPS_WITH_PENDING_DISPATCH),
            any(SqlParameterSource.class),
            anyGroupMapper()))
        .thenReturn(List.of(new OrderingGroup("isin:B")));

    List<OrderingGroup> groups = repository.findGroupsWithPendingDispatch("reprocess:l1:", 501);

    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    ArgumentCaptor<RowMapper<OrderingGroup>> mapper = groupMapperCaptor();
    verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.FIND_GROUPS_WITH_PENDING_DISPATCH),
            parameters.capture(),
            mapper.capture());
    assertThat(groups).containsExactly(new OrderingGroup("isin:B"));
    assertThat(parameters.getValue().getValue("keyPrefix")).isEqualTo("reprocess:l1:");
    assertThat(parameters.getValue().getValue("limit")).isEqualTo(501);
    ResultSet row = mock(ResultSet.class);
    when(row.getString("ordering_group")).thenReturn("isin:C");
    assertThat(mapper.getValue().mapRow(row, 0)).isEqualTo(new OrderingGroup("isin:C"));
    assertThat(JdbcIngestionRequestRepository.FIND_GROUPS_WITH_PENDING_DISPATCH)
        .contains("e.status = 'PENDING'", "e.destination = 'FILE_PROCESSING'")
        .contains("j.id = (e.payload ->> 'jobId')::uuid")
        .contains("starts_with(j.idempotency_key, :keyPrefix)")
        .contains("SELECT DISTINCT e.message_group COLLATE \"C\" AS ordering_group")
        .containsPattern("ORDER BY 1\\s+LIMIT :limit");
  }

  @Test
  void startsAtTheFirstGroupWithoutCursor() {
    repository.findOrderingGroups(NSDL, null, 100);

    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.FIND_ORDERING_GROUPS),
            parameters.capture(),
            anyGroupMapper());
    assertThat(parameters.getValue().hasValue("afterGroup")).isTrue();
    assertThat(parameters.getValue().getValue("afterGroup")).isNull();
  }

  @Test
  void readsTheLatestCompletedJobOfTheDatasetWithItsSubmission() throws SQLException {
    repository.findLatestCompleted(NSDL, new OrderingGroup("isin:INE121A07QY9"));

    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    ArgumentCaptor<RowMapper<StoredSubmission>> mapper = storedMapperCaptor();
    verify(jdbc)
        .query(
            eq(JdbcIngestionRequestRepository.FIND_LATEST_COMPLETED),
            parameters.capture(),
            mapper.capture());
    assertThat(parameters.getValue().getValue("datasetUrn")).isEqualTo(NSDL.value());
    assertThat(parameters.getValue().getValue("orderingGroup")).isEqualTo("isin:INE121A07QY9");
    assertThat(JdbcIngestionRequestRepository.FIND_LATEST_COMPLETED)
        .contains("dataset_urn = :datasetUrn", "status IN ('COMPLETED', 'COMPLETED_WITH_ERRORS')")
        .contains("ORDER BY acceptance_sequence DESC", "LIMIT 1");

    ResultSet row = mock(ResultSet.class);
    when(row.getObject("id", UUID.class)).thenReturn(ID);
    when(row.getString("dataset_urn")).thenReturn(NSDL.value());
    when(row.getString("subject")).thenReturn("isin/INE121A07QY9");
    when(row.getString("ordering_group")).thenReturn("isin:INE121A07QY9");
    when(row.getString("event_source")).thenReturn("urn:bond-platform:service:data-fetch-service");
    when(row.getString("run_id")).thenReturn("run_202");
    when(row.getString("inputs")).thenReturn("{\"isin_code\": \"INE121A07QY9\"}");
    when(row.getString("manifest_bucket")).thenReturn("bucket");
    when(row.getString("manifest_key")).thenReturn("runs/run_202/manifest.json");
    when(row.getString("manifest_version_id")).thenReturn("v-1");
    when(row.getString("dataset_fingerprint")).thenReturn("sha256:fingerprint");
    when(row.getString("submission_event"))
        .thenReturn("{\"id\": \"event-1\", \"data\": {\"size\": 1.50, \"none\": null}}");
    when(row.getString("source_contract_id")).thenReturn("nsdl-security-json");
    when(row.getString("source_contract_version")).thenReturn("v4");
    when(row.getLong("acceptance_sequence")).thenReturn(7L);
    when(row.getObject("submitted_at", OffsetDateTime.class))
        .thenReturn(IngestionRequests.SUBMITTED_AT.atOffset(ZoneOffset.UTC));

    StoredSubmission stored = mapper.getValue().mapRow(row, 0);

    assertThat(stored)
        .isEqualTo(
            new StoredSubmission(
                new JobId(ID),
                NSDL,
                "isin/INE121A07QY9",
                new OrderingGroup("isin:INE121A07QY9"),
                "urn:bond-platform:service:data-fetch-service",
                "run_202",
                "{\"isin_code\": \"INE121A07QY9\"}",
                new ManifestLocation("bucket", "runs/run_202/manifest.json", "v-1"),
                "sha256:fingerprint",
                stored.submissionEvent(),
                new ContractId("nsdl-security-json", "v4"),
                7L,
                IngestionRequests.SUBMITTED_AT));
    // Numbers stay exact and JSON nulls stay, so the copied event keeps its content.
    assertThat(CanonicalJson.of(stored.submissionEvent()))
        .isEqualTo("{\"data\":{\"none\":null,\"size\":1.50},\"id\":\"event-1\"}");
    assertThatThrownBy(() -> stored.submissionEvent().put("id", "other"))
        .isInstanceOf(UnsupportedOperationException.class);

    when(row.getString("submission_event")).thenReturn("not json");
    assertThatThrownBy(() -> mapper.getValue().mapRow(row, 0))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining("not json");
  }

  @Test
  void asksWhetherLaterJobOfTheDatasetHasNotFailed() {
    when(jdbc.queryForObject(
            eq(JdbcIngestionRequestRepository.HAS_LATER_JOB_NOT_FAILED),
            any(SqlParameterSource.class),
            eq(Boolean.class)))
        .thenReturn(true, false, null);
    OrderingGroup group = new OrderingGroup("trade-date:2026-12-01");

    assertThat(repository.hasLaterJobNotFailed(BSE, group, 7)).isTrue();
    assertThat(repository.hasLaterJobNotFailed(BSE, group, 7)).isFalse();
    assertThat(repository.hasLaterJobNotFailed(BSE, group, 7)).isFalse();

    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc, times(3))
        .queryForObject(
            eq(JdbcIngestionRequestRepository.HAS_LATER_JOB_NOT_FAILED),
            parameters.capture(),
            eq(Boolean.class));
    assertThat(parameters.getValue().getValue("datasetUrn")).isEqualTo(BSE.value());
    assertThat(parameters.getValue().getValue("orderingGroup")).isEqualTo(group.value());
    assertThat(parameters.getValue().getValue("acceptanceSequence")).isEqualTo(7L);
    assertThat(JdbcIngestionRequestRepository.HAS_LATER_JOB_NOT_FAILED)
        .contains("dataset_urn = :datasetUrn", "acceptance_sequence > :acceptanceSequence")
        .contains("status <> 'FAILED'");
  }

  @SuppressWarnings("unchecked")
  private static RowMapper<OrderingGroup> anyGroupMapper() {
    return any(RowMapper.class);
  }

  @SuppressWarnings("unchecked")
  private static ArgumentCaptor<RowMapper<OrderingGroup>> groupMapperCaptor() {
    return ArgumentCaptor.forClass(RowMapper.class);
  }

  @SuppressWarnings("unchecked")
  private static ArgumentCaptor<RowMapper<StoredSubmission>> storedMapperCaptor() {
    return ArgumentCaptor.forClass(RowMapper.class);
  }

  private void queryReturns(List<AcceptedRequest> rows) {
    when(jdbc.query(any(String.class), any(SqlParameterSource.class), anyRowMapper()))
        .thenReturn(rows);
  }

  private SqlParameterSource boundTo(String statement) {
    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc).query(eq(statement), parameters.capture(), anyRowMapper());
    return parameters.getValue();
  }

  @SuppressWarnings("unchecked")
  private RowMapper<AcceptedRequest> capturedRowMapper() {
    ArgumentCaptor<RowMapper<AcceptedRequest>> mapper = ArgumentCaptor.forClass(RowMapper.class);
    verify(jdbc).query(any(String.class), any(SqlParameterSource.class), mapper.capture());
    return mapper.getValue();
  }

  @SuppressWarnings("unchecked")
  private static RowMapper<AcceptedRequest> anyRowMapper() {
    return any(RowMapper.class);
  }
}
