package com.bondplatform.dataprocessing.admission.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.contract.adapter.config.ClasspathContractCatalog;
import com.bondplatform.dataprocessing.contract.adapter.config.ContractProperties.ContractPair;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.application.PinnedContracts;
import com.bondplatform.dataprocessing.contract.domain.ContractHash;
import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.domain.AcceptedRequest;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.job.domain.ManifestLocation;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredSubmission;
import com.bondplatform.dataprocessing.outbox.domain.NewOutboxEvent;
import com.bondplatform.dataprocessing.outbox.domain.OutboxDestination;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Test cases U-ADM-05 and U-ADM-06, and the two-dataset case of U-ADM-07 (decision 0026 as amended
 * by 0027), with an in-memory job table and a fixed clock.
 */
class ReadmitStoredJobsTest {

  private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
  private static final Instant YESTERDAY = NOW.minus(Duration.ofDays(1));
  private static final ContractRegistry CONTRACTS =
      new ClasspathContractCatalog(
              new YamlContractLoader(), new ContractValidator(RuleRegistry.standard()))
          .load(
              List.of(
                  new ContractPair("bse-debt-bhavcopy-csv-v3", "bse-debt-bhavcopy-mapping-v3"),
                  new ContractPair("nsdl-security-json-v5", "nsdl-security-mapping-v5")));
  private static final ContractId NSDL_V4 = new ContractId("nsdl-security-json", "v4");
  private static final ContractId NSDL_V5 = new ContractId("nsdl-security-json", "v5");
  private static final ContractId BSE_V2 = new ContractId("bse-debt-bhavcopy-csv", "v2");
  private static final DatasetUrn ICDM =
      new DatasetUrn("urn:bond-platform:dataset:bse-icdm-trades");
  private static final ReprocessLabel LABEL = new ReprocessLabel("bond-page-data-1");
  private static final String SOURCE = "urn:bond-platform:service:data-fetch-service";

  private final JobTable jobs = new JobTable();
  private final List<NewOutboxEvent> outbox = new ArrayList<>();
  private final List<String> calls = jobs.calls;
  private final AtomicLong nextId = new AtomicLong(1000);
  private final ReadmitStoredJobs readmit =
      new ReadmitStoredJobs(
          CONTRACTS,
          jobs,
          event -> {
            calls.add("outbox");
            outbox.add(event);
          },
          new RecordingTransactions(calls),
          Clock.fixed(NOW, ZoneOffset.UTC),
          () -> new UUID(0, nextId.getAndIncrement()));

  // U-ADM-05: the latest completed job of each group; of an ISIN with two completed runs only the
  // later is readmitted
  @Test
  void readmitsTheLatestCompletedJobOfEachGroup() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    Row later = jobs.nsdl("run_a2", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    Row withErrors =
        jobs.nsdl("run_b1", "INE000000B01", JobStatus.COMPLETED_WITH_ERRORS, NSDL_V4, YESTERDAY);

    ReadmissionCounts counts = readmit.readmit(ReprocessDataset.NSDL, LABEL, null);

    assertThat(counts).isEqualTo(new ReadmissionCounts(2, 0, 0, 0));
    assertThat(jobs.inserted)
        .extracting(NewIngestionRequest::idempotencyKey)
        .containsExactly(
            "reprocess:bond-page-data-1:" + later.id,
            "reprocess:bond-page-data-1:" + withErrors.id);
    assertThat(outbox).hasSize(2);
  }

  // U-ADM-05
  @ParameterizedTest
  @EnumSource(
      value = JobStatus.class,
      names = {"QUEUED", "PROCESSING", "RETRY_PENDING", "FAILED"})
  void groupWithoutCompletedJobIsSkipped(JobStatus status) {
    jobs.nsdl("run_a1", "INE000000A01", status, NSDL_V4, YESTERDAY);

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobs.inserted).isEmpty();
    assertThat(outbox).isEmpty();
  }

  // U-ADM-05: step 2
  @Test
  void candidatePinningTheCurrentSourceVersionIsSkipped() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_a2", "INE000000A01", JobStatus.COMPLETED, NSDL_V5, YESTERDAY);

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobs.inserted).isEmpty();
  }

  // U-ADM-05: step 3, at the boundary
  @Test
  void candidateSubmittedMoreThan29DaysAgoIsSkipped() {
    jobs.nsdl(
        "run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, NOW.minus(Duration.ofDays(29)));
    jobs.nsdl(
        "run_b1",
        "INE000000B01",
        JobStatus.COMPLETED,
        NSDL_V4,
        NOW.minus(Duration.ofDays(29)).minusSeconds(1));

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(1, 0, 0, 1));
    assertThat(jobs.inserted).extracting(NewIngestionRequest::runId).containsExactly("run_a1");
  }

  // U-ADM-05: step 4
  @ParameterizedTest
  @EnumSource(
      value = JobStatus.class,
      names = {"QUEUED", "PROCESSING", "RETRY_PENDING"})
  void laterJobThatHasNotFailedBlocksTheGroup(JobStatus status) {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_a2", "INE000000A01", status, NSDL_V5, NOW);

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobs.inserted).isEmpty();
  }

  // U-ADM-05: a later FAILED job wrote nothing, so it does not block
  @Test
  void laterFailedJobDoesNotBlockTheGroup() {
    Row candidate = jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_a2", "INE000000A01", JobStatus.FAILED, NSDL_V5, NOW);

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    assertThat(jobs.inserted.get(0).idempotencyKey()).endsWith(":" + candidate.id);
  }

  // U-ADM-05: ascending order after the cursor, across pages of groups
  @Test
  void walksEveryGroupInAscendingOrderAfterTheCursor() {
    List<String> isins =
        IntStream.range(0, 2 * ReadmitStoredJobs.GROUP_PAGE_SIZE + 5)
            .mapToObj(n -> String.format("INE%06dZ01", n))
            .toList();
    isins
        .reversed()
        .forEach(isin -> jobs.nsdl("run_" + isin, isin, JobStatus.COMPLETED, NSDL_V4, YESTERDAY));

    ReadmissionCounts counts =
        readmit.readmit(ReprocessDataset.NSDL, LABEL, new OrderingGroup("isin:" + isins.get(2)));

    List<String> expected = isins.subList(3, isins.size()).stream().map(i -> "isin:" + i).toList();
    assertThat(counts.admitted()).isEqualTo(expected.size());
    assertThat(jobs.locked).extracting(OrderingGroup::value).containsExactlyElementsOf(expected);
  }

  // U-ADM-05: a full last page is followed by one more, empty read
  @Test
  void exactlyOnePageOfGroupsIsWalkedCompletely() {
    IntStream.range(0, ReadmitStoredJobs.GROUP_PAGE_SIZE)
        .mapToObj(n -> String.format("INE%06dZ01", n))
        .forEach(isin -> jobs.nsdl("run_" + isin, isin, JobStatus.COMPLETED, NSDL_V4, YESTERDAY));

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null).admitted())
        .isEqualTo(ReadmitStoredJobs.GROUP_PAGE_SIZE);
    assertThat(jobs.groupPages).isEqualTo(2);
  }

  // U-ADM-06: identity, copied submission, current contracts, one dispatch event, lock first
  @Test
  void newJobCopiesTheSubmissionUnderTheReprocessIdentity() {
    Row original = jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);

    ReadmissionOutcome outcome =
        readmit.readmitGroup(ReprocessDataset.NSDL, LABEL, new OrderingGroup("isin:INE000000A01"));

    assertThat(outcome).isEqualTo(ReadmissionOutcome.ADMITTED);
    NewIngestionRequest request = jobs.inserted.get(0);
    String eventId = "urn:bond-platform:reprocess:bond-page-data-1:" + original.id;
    Map<String, Object> expectedEvent = new LinkedHashMap<>(original.event);
    expectedEvent.put("id", eventId);
    String canonical = CanonicalJson.of(expectedEvent);
    PinnedContracts current = CONTRACTS.contractsFor(ReprocessDataset.NSDL.urn());
    assertThat(request)
        .isEqualTo(
            new NewIngestionRequest(
                new JobId(new UUID(0, 1000)),
                "reprocess:bond-page-data-1:" + original.id,
                ContractHash.of(canonical.getBytes(StandardCharsets.UTF_8)),
                ReprocessDataset.NSDL.urn(),
                "isin/INE000000A01",
                new OrderingGroup("isin:INE000000A01"),
                SOURCE,
                eventId,
                "run_a1",
                "{\"isin_code\": \"INE000000A01\"}",
                new ManifestLocation("bucket", "runs/run_a1/manifest.json", "version-run_a1"),
                "sha256:fingerprint-run_a1",
                canonical,
                new NewIngestionRequest.PinnedContractVersions(
                    NSDL_V5,
                    current.sourceHash(),
                    new ContractId("nsdl-security-mapping", "v5"),
                    current.mappingHash()),
                NOW));
    // Every attribute but the id is the original's: time and data included.
    assertThat(canonical)
        .contains("\"time\":\"2026-09-27T14:30:00Z\"")
        .contains("\"event_id\":\"evt_run_a1\"")
        .doesNotContain("urn:bond-platform:submission:run_a1");
    Row stored = jobs.rows.getLast();
    assertThat(outbox)
        .containsExactly(
            new NewOutboxEvent(
                new UUID(0, 1001),
                OutboxDestination.FILE_PROCESSING,
                "isin:INE000000A01",
                stored.sequence,
                "{\"jobId\":\"" + stored.id + "\"}",
                NOW));
    assertThat(calls)
        .containsExactly(
            "begin", "lock", "candidate", "later", "find", "insert", "outbox", "commit");
  }

  // U-ADM-06: reruns with the same label admit nothing; a new label readmits only the failed group
  @Test
  void rerunWithTheSameLabelAdmitsNothing() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_b1", "INE000000B01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_c1", "INE000000C01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(3, 0, 0, 0));
    jobs.statusOfReprocessJob("isin:INE000000A01", JobStatus.COMPLETED);
    jobs.statusOfReprocessJob("isin:INE000000C01", JobStatus.FAILED);
    // the job of group B stays QUEUED

    ReadmissionCounts rerun = readmit.readmit(ReprocessDataset.NSDL, LABEL, null);

    assertThat(rerun).isEqualTo(new ReadmissionCounts(0, 0, 1, 2));
    assertThat(jobs.inserted).hasSize(3);
    assertThat(outbox).hasSize(3);

    ReadmissionCounts newLabel =
        readmit.readmit(ReprocessDataset.NSDL, new ReprocessLabel("bond-page-data-2"), null);

    assertThat(newLabel).isEqualTo(new ReadmissionCounts(1, 0, 0, 2));
    assertThat(jobs.inserted.getLast().idempotencyKey()).startsWith("reprocess:bond-page-data-2:");
    assertThat(jobs.inserted.getLast().runId()).isEqualTo("run_c1");
    assertThat(outbox).hasSize(4);
  }

  // U-ADM-06: a job with the label's key and event identity that has not failed is
  // ALREADY_ADMITTED
  @Test
  void existingJobWithTheIdentityThatHasNotFailedIsAlreadyAdmitted() {
    Row original = jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.add(holder(original, true, true));

    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 1, 0, 1));
    assertThat(jobs.inserted).isEmpty();
    assertThat(outbox).isEmpty();
  }

  // U-ADM-06: an identity held only in part, or by two jobs, was not given by this command
  @ParameterizedTest
  @ValueSource(strings = {"key only", "event only", "two jobs"})
  void identityHeldByAnotherJobFailsLoudly(String held) {
    Row original = jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    switch (held) {
      case "key only" -> jobs.add(holder(original, true, false));
      case "event only" -> jobs.add(holder(original, false, true));
      default -> {
        jobs.add(holder(original, true, false));
        jobs.add(holder(original, false, true));
      }
    }
    OrderingGroup group = new OrderingGroup("isin:INE000000A01");

    assertThatIllegalStateException()
        .isThrownBy(() -> readmit.readmitGroup(ReprocessDataset.NSDL, LABEL, group))
        .withMessage("A reprocess identity is held by another job");
    assertThat(jobs.inserted).isEmpty();
    assertThat(outbox).isEmpty();
  }

  /** Returns a completed job elsewhere holding the readmission's key, event identity or both. */
  private static Row holder(Row original, boolean key, boolean event) {
    JobId id = new JobId(original.id);
    return new Row(
        UUID.randomUUID(),
        ReprocessDataset.NSDL.urn(),
        new OrderingGroup("isin:elsewhere"),
        JobStatus.COMPLETED,
        NSDL_V5,
        YESTERDAY,
        key ? LABEL.idempotencyKeyFor(id) : "other-key-" + UUID.randomUUID(),
        event ? LABEL.eventIdFor(id) : "other-event-" + UUID.randomUUID(),
        Map.of());
  }

  // U-ADM-06: another transaction committed the same identity between lookup and insert
  @ParameterizedTest
  @EnumSource(
      value = JobStatus.class,
      names = {"QUEUED", "FAILED"})
  void identityCommittedMeanwhileIsRecognised(JobStatus status) {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.committedBeforeInsert = status;

    ReadmissionOutcome outcome =
        readmit.readmitGroup(ReprocessDataset.NSDL, LABEL, new OrderingGroup("isin:INE000000A01"));

    assertThat(outcome)
        .isEqualTo(
            status == JobStatus.FAILED
                ? ReadmissionOutcome.PREVIOUSLY_FAILED
                : ReadmissionOutcome.ALREADY_ADMITTED);
    assertThat(outbox).isEmpty();
  }

  @Test
  void readmissionNeitherStoredNorFoundIsAnError() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.refuseInserts = true;

    assertThatIllegalStateException()
        .isThrownBy(
            () ->
                readmit.readmitGroup(
                    ReprocessDataset.NSDL, LABEL, new OrderingGroup("isin:INE000000A01")))
        .withMessageContaining("neither stored nor found");
    assertThat(outbox).isEmpty();
  }

  // U-ADM-07 (decision 0027): a reported-trades job neither hides the bhavcopy nor is readmitted
  @Test
  void reportedTradesJobsNeitherBlockNorBecomeCandidates() {
    final Row bhavcopy = jobs.bse("run_f1", "2026-12-01", BSE_V2, JobStatus.COMPLETED);
    jobs.icdm("run_i1", "2026-12-01", JobStatus.COMPLETED);
    jobs.icdm("run_i2", "2026-12-01", JobStatus.QUEUED);
    jobs.icdm("run_i3", "2026-12-02", JobStatus.COMPLETED);

    ReadmissionCounts counts = readmit.readmit(ReprocessDataset.BSE, LABEL, null);

    assertThat(counts).isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
    assertThat(jobs.locked)
        .extracting(OrderingGroup::value)
        .containsExactly("trade-date:2026-12-01");
    assertThat(jobs.inserted).hasSize(1);
    NewIngestionRequest request = jobs.inserted.get(0);
    assertThat(request.idempotencyKey()).endsWith(":" + bhavcopy.id);
    assertThat(request.dataset()).isEqualTo(ReprocessDataset.BSE.urn());
    assertThat(request.contracts().source())
        .isEqualTo(new ContractId("bse-debt-bhavcopy-csv", "v3"));
    assertThat(readmit.readmit(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(ReadmissionCounts.NONE);
  }

  /** One row of the job table. */
  private static final class Row {
    final UUID id;
    final DatasetUrn dataset;
    final OrderingGroup group;
    JobStatus status;
    final ContractId source;
    final Instant submittedAt;
    final String key;
    final String eventId;
    final Map<String, Object> event;
    long sequence;

    Row(
        UUID id,
        DatasetUrn dataset,
        OrderingGroup group,
        JobStatus status,
        ContractId source,
        Instant submittedAt,
        String key,
        String eventId,
        Map<String, Object> event) {
      this.id = id;
      this.dataset = dataset;
      this.group = group;
      this.status = status;
      this.source = source;
      this.submittedAt = submittedAt;
      this.key = key;
      this.eventId = eventId;
      this.event = event;
    }

    StoredSubmission stored() {
      String runId = key;
      return new StoredSubmission(
          new JobId(id),
          dataset,
          String.valueOf(event.get("subject")),
          group,
          SOURCE,
          runId,
          inputsOf(event),
          new ManifestLocation("bucket", "runs/" + runId + "/manifest.json", "version-" + runId),
          "sha256:fingerprint-" + runId,
          event,
          source,
          sequence,
          submittedAt);
    }

    AcceptedRequest accepted() {
      return new AcceptedRequest(
          new JobId(id), key, "hash", SOURCE, eventId, key, group, sequence, status, submittedAt);
    }

    @SuppressWarnings("unchecked")
    private static String inputsOf(Map<String, Object> event) {
      if (!(event.get("data") instanceof Map<?, ?>)) {
        return "{}"; // a row stored by the use case under test keeps no event here
      }
      Map<String, Object> data = (Map<String, Object>) Objects.requireNonNull(event.get("data"));
      Map<String, Object> inputs = (Map<String, Object>) Objects.requireNonNull(data.get("inputs"));
      StringBuilder text = new StringBuilder("{");
      inputs.forEach((name, value) -> text.append("\"" + name + "\": \"" + value + "\""));
      return text.append("}").toString();
    }
  }

  /** The ingestion-request table in memory, recording each call in order. */
  private static final class JobTable implements IngestionRequestRepository {

    final List<Row> rows = new ArrayList<>();
    final List<NewIngestionRequest> inserted = new ArrayList<>();
    final List<OrderingGroup> locked = new ArrayList<>();
    final List<String> calls = new ArrayList<>();
    int groupPages;
    boolean refuseInserts;
    @Nullable JobStatus committedBeforeInsert;
    private long nextSequence = 1;

    Row add(Row row) {
      row.sequence = nextSequence++;
      rows.add(row);
      return row;
    }

    Row nsdl(String runId, String isin, JobStatus status, ContractId source, Instant submittedAt) {
      Map<String, Object> event = SubmissionEvents.nsdl(runId, isin);
      return add(
          new Row(
              UUID.randomUUID(),
              ReprocessDataset.NSDL.urn(),
              new OrderingGroup("isin:" + isin),
              status,
              source,
              submittedAt,
              runId,
              String.valueOf(event.get("id")),
              event));
    }

    Row bse(String runId, String tradeDate, ContractId source, JobStatus status) {
      Map<String, Object> event = SubmissionEvents.bse(runId, tradeDate);
      return add(
          new Row(
              UUID.randomUUID(),
              ReprocessDataset.BSE.urn(),
              new OrderingGroup("trade-date:" + tradeDate),
              status,
              source,
              YESTERDAY,
              runId,
              String.valueOf(event.get("id")),
              event));
    }

    void icdm(String runId, String tradeDate, JobStatus status) {
      Map<String, Object> event = SubmissionEvents.bse(runId, tradeDate);
      event.put("dataschema", ICDM.value());
      add(
          new Row(
              UUID.randomUUID(),
              ICDM,
              new OrderingGroup("trade-date:" + tradeDate),
              status,
              new ContractId("bse-icdm-trades-csv", "v1"),
              YESTERDAY,
              runId,
              String.valueOf(event.get("id")),
              event));
    }

    void statusOfReprocessJob(String group, JobStatus status) {
      rows.stream()
          .filter(row -> row.group.value().equals(group) && row.key.startsWith("reprocess:"))
          .forEach(row -> row.status = status);
    }

    @Override
    public Optional<AcceptedRequest> insertIfAbsent(NewIngestionRequest request) {
      calls.add("insert");
      if (committedBeforeInsert != null) {
        add(rowOf(request, committedBeforeInsert));
        return Optional.empty();
      }
      boolean exists =
          rows.stream()
              .anyMatch(
                  row ->
                      row.key.equals(request.idempotencyKey())
                          || row.eventId.equals(request.eventId()));
      if (exists || refuseInserts) {
        return Optional.empty();
      }
      inserted.add(request);
      return Optional.of(add(rowOf(request, JobStatus.QUEUED)).accepted());
    }

    private static Row rowOf(NewIngestionRequest request, JobStatus status) {
      return new Row(
          request.id().value(),
          request.dataset(),
          request.orderingGroup(),
          status,
          request.contracts().source(),
          request.submittedAt(),
          request.idempotencyKey(),
          request.eventId(),
          Map.of());
    }

    @Override
    public void lockOrderingGroup(OrderingGroup group) {
      calls.add("lock");
      locked.add(group);
    }

    @Override
    public List<AcceptedRequest> findByIdempotencyKeyOrEvent(
        String idempotencyKey, String eventSource, String eventId) {
      calls.add("find");
      return rows.stream()
          .filter(row -> row.key.equals(idempotencyKey) || row.eventId.equals(eventId))
          .map(Row::accepted)
          .toList();
    }

    @Override
    public List<OrderingGroup> findOrderingGroups(
        DatasetUrn dataset, @Nullable OrderingGroup after, int limit) {
      groupPages++;
      return rows.stream()
          .filter(row -> row.dataset.equals(dataset))
          .map(row -> row.group)
          .distinct()
          .filter(group -> after == null || group.value().compareTo(after.value()) > 0)
          .sorted(Comparator.comparing(OrderingGroup::value))
          .limit(limit)
          .toList();
    }

    @Override
    public Optional<StoredSubmission> findLatestCompleted(DatasetUrn dataset, OrderingGroup group) {
      calls.add("candidate");
      return rows.stream()
          .filter(row -> row.dataset.equals(dataset) && row.group.equals(group))
          .filter(
              row ->
                  row.status == JobStatus.COMPLETED
                      || row.status == JobStatus.COMPLETED_WITH_ERRORS)
          .max(Comparator.comparingLong(row -> row.sequence))
          .map(Row::stored);
    }

    @Override
    public boolean hasLaterJobNotFailed(
        DatasetUrn dataset, OrderingGroup group, long acceptanceSequence) {
      calls.add("later");
      return rows.stream()
          .anyMatch(
              row ->
                  row.dataset.equals(dataset)
                      && row.group.equals(group)
                      && row.sequence > acceptanceSequence
                      && row.status != JobStatus.FAILED);
    }
  }

  /** Runs each callback as one transaction, recording where it begins and commits. */
  private record RecordingTransactions(List<String> calls) implements TransactionOperations {

    @Override
    public <T> T execute(TransactionCallback<T> action) {
      calls.add("begin");
      T result = action.doInTransaction(new SimpleTransactionStatus());
      calls.add("commit");
      return result;
    }
  }
}
