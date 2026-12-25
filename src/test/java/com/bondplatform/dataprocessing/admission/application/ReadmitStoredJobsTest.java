package com.bondplatform.dataprocessing.admission.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.admission.domain.ReprocessStopReason;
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
import com.bondplatform.dataprocessing.outbox.application.OutboxDeliveryStore;
import com.bondplatform.dataprocessing.outbox.application.OutboxDispatcher;
import com.bondplatform.dataprocessing.outbox.application.OutboxEventStore;
import com.bondplatform.dataprocessing.outbox.application.QueuePublishException;
import com.bondplatform.dataprocessing.outbox.application.QueuePublisher;
import com.bondplatform.dataprocessing.outbox.domain.NewOutboxEvent;
import com.bondplatform.dataprocessing.outbox.domain.OutboxDestination;
import com.bondplatform.dataprocessing.outbox.domain.OutboxEvent;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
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
                  new ContractPair("nsdl-security-json-v6", "nsdl-security-mapping-v6")));
  private static final ContractId NSDL_V4 = new ContractId("nsdl-security-json", "v4");
  private static final ContractId NSDL_V6 = new ContractId("nsdl-security-json", "v6");
  private static final ContractId BSE_V2 = new ContractId("bse-debt-bhavcopy-csv", "v2");
  private static final DatasetUrn ICDM =
      new DatasetUrn("urn:bond-platform:dataset:bse-icdm-trades");
  private static final ReprocessLabel LABEL = new ReprocessLabel("bond-page-data-1");
  private static final String SOURCE = "urn:bond-platform:service:data-fetch-service";
  private static final Duration BUDGET = Duration.ofMinutes(4);

  private final MutableClock clock = new MutableClock(NOW);
  private final JobTable jobs = new JobTable();
  private final List<NewOutboxEvent> outbox = new ArrayList<>();
  private final List<String> calls = jobs.calls;
  private final Outbox events = new Outbox(outbox, calls);
  private final Queue queue = new Queue(calls, clock);
  private final OutboxDispatcher dispatcher = new OutboxDispatcher(events, queue, clock);
  private final RecordingTransactions transactions =
      new RecordingTransactions(calls, () -> dispatcher.deliverCommitted(events.committed()));
  private final AtomicLong nextId = new AtomicLong(1000);
  private final RecordedMetrics metrics = new RecordedMetrics();
  private final ReadmissionTelemetry telemetry = new ReadmissionTelemetry(metrics);
  private final ReadmitStoredJobs readmit =
      new ReadmitStoredJobs(
          CONTRACTS,
          jobs,
          events,
          events,
          new ReprocessCatchUp(jobs, events, dispatcher, telemetry, clock),
          telemetry,
          transactions,
          clock,
          () -> new UUID(0, nextId.getAndIncrement()));

  {
    jobs.outbox = events;
  }

  /** Runs a whole batch well inside its time budget and returns its counts; it must finish. */
  private ReadmissionCounts countsOf(
      ReprocessDataset dataset, ReprocessLabel label, @Nullable OrderingGroup afterGroup) {
    ReadmissionBatch batch = readmit.readmit(dataset, label, afterGroup, NOW.plus(BUDGET));
    assertThat(batch.done()).as("done").isTrue();
    assertThat(batch.nextGroup()).isNull();
    return batch.counts();
  }

  // U-ADM-05: the latest completed job of each group; of an ISIN with two completed runs only the
  // later is readmitted
  @Test
  void readmitsTheLatestCompletedJobOfEachGroup() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    Row later = jobs.nsdl("run_a2", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    Row withErrors =
        jobs.nsdl("run_b1", "INE000000B01", JobStatus.COMPLETED_WITH_ERRORS, NSDL_V4, YESTERDAY);

    ReadmissionCounts counts = countsOf(ReprocessDataset.NSDL, LABEL, null);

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

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobs.inserted).isEmpty();
    assertThat(outbox).isEmpty();
  }

  // U-ADM-05: step 2
  @Test
  void candidatePinningTheCurrentSourceVersionIsSkipped() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_a2", "INE000000A01", JobStatus.COMPLETED, NSDL_V6, YESTERDAY);

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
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

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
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
    jobs.nsdl("run_a2", "INE000000A01", status, NSDL_V6, NOW);

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(0, 0, 0, 1));
    assertThat(jobs.inserted).isEmpty();
  }

  // U-ADM-05: a later FAILED job wrote nothing, so it does not block
  @Test
  void laterFailedJobDoesNotBlockTheGroup() {
    Row candidate = jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_a2", "INE000000A01", JobStatus.FAILED, NSDL_V6, NOW);

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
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
        countsOf(ReprocessDataset.NSDL, LABEL, new OrderingGroup("isin:" + isins.get(2)));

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

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null).admitted())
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
                    NSDL_V6,
                    current.sourceHash(),
                    new ContractId("nsdl-security-mapping", "v6"),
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
            "begin", "lock", "candidate", "later", "find", "insert", "outbox", "commit", "send");
  }

  // U-ADM-06: reruns with the same label admit nothing; a new label readmits only the failed group
  @Test
  void rerunWithTheSameLabelAdmitsNothing() {
    jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_b1", "INE000000B01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    jobs.nsdl("run_c1", "INE000000C01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(3, 0, 0, 0));
    jobs.statusOfReprocessJob("isin:INE000000A01", JobStatus.COMPLETED);
    jobs.statusOfReprocessJob("isin:INE000000C01", JobStatus.FAILED);
    // the job of group B stays QUEUED

    ReadmissionCounts rerun = countsOf(ReprocessDataset.NSDL, LABEL, null);

    assertThat(rerun).isEqualTo(new ReadmissionCounts(0, 0, 1, 2));
    assertThat(jobs.inserted).hasSize(3);
    assertThat(outbox).hasSize(3);

    ReadmissionCounts newLabel =
        countsOf(ReprocessDataset.NSDL, new ReprocessLabel("bond-page-data-2"), null);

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

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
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
        NSDL_V6,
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

    ReadmissionCounts counts = countsOf(ReprocessDataset.BSE, LABEL, null);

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
    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null)).isEqualTo(ReadmissionCounts.NONE);
  }

  // U-ADM-07: a send failing after the third group's commit stops the batch there
  @Test
  void sendFailingAfterCommitStopsTheBatchAtThatGroup() {
    final Row[] originals = fourCompletedGroups();
    queue.acceptBeforeDown = 2;

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch)
        .isEqualTo(
            new ReadmissionBatch(
                false,
                group("C"),
                ReprocessStopReason.SEND_FAILED,
                new ReadmissionCounts(3, 0, 0, 0),
                1,
                0));
    assertThat(jobs.locked).containsExactly(group("A"), group("B"), group("C"));
    assertThat(calls).filteredOn("candidate"::equals).hasSize(3);
    assertThat(jobs.inserted).hasSize(3);
    assertThat(events.pending).hasSize(1);
    assertThat(events.pending.values().iterator().next().payloadJson())
        .isEqualTo("{\"jobId\":\"" + jobs.reprocessJobOf(originals[2]).id + "\"}");
  }

  // U-ADM-07: the next invocation with the label first delivers the group's pending events, the
  // live job queued behind included, in order, then admits the groups left
  @Test
  void nextInvocationDeliversThePendingEventsBeforeAnyCandidate() {
    final Row[] originals = fourCompletedGroups();
    queue.acceptBeforeDown = 2;
    final OrderingGroup stoppedAt =
        readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline()).nextGroup();
    Row live = jobs.nsdl("run_c2", "INE000000C01", JobStatus.QUEUED, NSDL_V6, NOW);
    events.pendingFor(live);
    queue.acceptBeforeDown = Integer.MAX_VALUE;
    queue.sent.clear();
    calls.clear();

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, stoppedAt, deadline());

    assertThat(batch)
        .isEqualTo(new ReadmissionBatch(true, null, null, new ReadmissionCounts(1, 0, 0, 0), 0, 2));
    assertThat(queue.sent)
        .extracting(OutboxEvent::payloadJson)
        .containsExactly(
            "{\"jobId\":\"" + jobs.reprocessJobOf(originals[2]).id + "\"}",
            "{\"jobId\":\"" + live.id + "\"}",
            "{\"jobId\":\"" + jobs.reprocessJobOf(originals[3]).id + "\"}");
    // Both catch-up sends come before the group walk takes its first lock.
    assertThat(calls.subList(0, 3)).containsExactly("send", "send", "begin");
    assertThat(events.pending).isEmpty();
  }

  // U-ADM-07: a rerun from the start skips the groups whose jobs are queued (step 4)
  @Test
  void rerunFromTheStartAfterSendFailureAdmitsEachGroupOnce() {
    fourCompletedGroups();
    queue.acceptBeforeDown = 2;
    readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());
    queue.acceptBeforeDown = Integer.MAX_VALUE;

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.counts()).isEqualTo(new ReadmissionCounts(1, 0, 0, 3));
    assertThat(batch.delivered()).isEqualTo(1);
    assertThat(jobs.inserted).hasSize(4);
  }

  // U-ADM-07: the catch-up sends nothing of another label's groups and no SECURITY_DETAILS event
  @Test
  void catchUpLeavesOtherLabelsAndDetailRequestsAlone() {
    Row original = jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V6, YESTERDAY);
    Row otherLabel = jobs.add(reprocessJob(original, new ReprocessLabel("other-label")));
    events.pendingFor(otherLabel);
    Row live = jobs.nsdl("run_a2", "INE000000A01", JobStatus.QUEUED, NSDL_V6, NOW);
    events.pendingFor(live);
    events.store(
        new NewOutboxEvent(
            UUID.randomUUID(),
            OutboxDestination.SECURITY_DETAILS,
            "isin:INE000000A01",
            null,
            "{\"jobId\":\"" + live.id + "\"}",
            NOW));

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.done()).isTrue();
    assertThat(batch.delivered()).isZero();
    assertThat(queue.sent).isEmpty();
    assertThat(events.pending).hasSize(3);
  }

  // U-ADM-07: catch-up goes group by group in ascending order, events in ordering-key order; a
  // failed send ends only its group, and the batch then admits nothing
  @Test
  void failedCatchUpSendEndsItsGroupAndTheBatchAdmitsNothing() {
    final Row b = reprocessJobPending("INE000000B01");
    final Row liveB = liveJobPending("INE000000B01");
    final Row a = reprocessJobPending("INE000000A01");
    final Row liveA = liveJobPending("INE000000A01");
    queue.refused.add(eventOf(b));
    OrderingGroup after = group("0");
    calls.clear();

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, after, deadline());

    assertThat(batch)
        .isEqualTo(
            new ReadmissionBatch(
                false, after, ReprocessStopReason.SEND_FAILED, ReadmissionCounts.NONE, 0, 2));
    assertThat(queue.sent)
        .extracting(OutboxEvent::payloadJson)
        .containsExactly(payloadOf(a), payloadOf(liveA));
    assertThat(events.pending.keySet()).containsExactlyInAnyOrder(eventOf(b), eventOf(liveB));
    assertThat(calls).containsExactly("send", "send", "send");
  }

  // U-ADM-07: a label event sent while a live event behind it failed leaves the group to the next
  // invocation with the label, which finds it by the label's job and sends the live event
  @Test
  void liveEventLeftBehindTheLabelsSentEventIsSentByTheNextInvocation() {
    final Row job = reprocessJobPending("INE000000A01");
    final Row live = liveJobPending("INE000000A01");
    queue.refused.add(eventOf(live));

    ReadmissionBatch first = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(first.stopReason()).isEqualTo(ReprocessStopReason.SEND_FAILED);
    assertThat(first.delivered()).isEqualTo(1);
    assertThat(events.pending.keySet()).containsExactly(eventOf(live));
    queue.refused.clear();

    ReadmissionBatch second = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(second.done()).isTrue();
    assertThat(second.delivered()).isEqualTo(1);
    assertThat(queue.sent)
        .extracting(OutboxEvent::payloadJson)
        .containsExactly(payloadOf(job), payloadOf(live));
    assertThat(events.pending).isEmpty();
  }

  // U-ADM-07: 500 sends end the catch-up while one of 501 pending events is left; the next
  // invocation continues it
  @Test
  void catchUpStopsAfter500SendsAndTheNextInvocationContinues() {
    for (int n = 0; n <= ReprocessCatchUp.MAX_SENDS; n++) {
      reprocessJobPending(String.format("INE%06dZ01", n));
    }

    ReadmissionBatch first = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(first)
        .isEqualTo(
            new ReadmissionBatch(
                false, null, ReprocessStopReason.CATCH_UP_LIMIT, ReadmissionCounts.NONE, 0, 500));
    assertThat(events.pending).hasSize(1);
    assertThat(jobs.locked).isEmpty();

    ReadmissionBatch second = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(second.delivered()).isEqualTo(1);
    assertThat(second.done()).isTrue();
    assertThat(second.counts()).isEqualTo(new ReadmissionCounts(0, 0, 0, 501));
    assertThat(events.pending).isEmpty();
  }

  // U-ADM-07: exactly 500 pending events are all sent and the batch goes on
  @Test
  void catchUpOfExactly500EventsIsComplete() {
    reprocessJobPending("INE000000A01");
    for (int n = 1; n < ReprocessCatchUp.MAX_SENDS; n++) {
      liveJobPending("INE000000A01");
    }

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.done()).isTrue();
    assertThat(batch.delivered()).isEqualTo(500);
  }

  // U-ADM-07: the catch-up starts no send once 60 seconds have passed
  @Test
  void catchUpStopsAfter60Seconds() {
    reprocessJobPending("INE000000A01");
    for (int n = 0; n < 3; n++) {
      liveJobPending("INE000000A01");
    }
    queue.sendTime = Duration.ofSeconds(20);

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.stopReason()).isEqualTo(ReprocessStopReason.CATCH_UP_LIMIT);
    assertThat(batch.delivered()).isEqualTo(3);
    assertThat(events.pending).hasSize(1);
  }

  // U-ADM-07: nor once the invocation's own deadline, when it comes first
  @Test
  void catchUpStopsAtAnEarlierDeadline() {
    reprocessJobPending("INE000000A01");
    liveJobPending("INE000000A01");
    queue.sendTime = Duration.ofSeconds(20);

    ReadmissionBatch batch =
        readmit.readmit(ReprocessDataset.NSDL, LABEL, null, NOW.plusSeconds(20));

    // D-3b1 review R1: the invocation's own deadline is its time budget, not the catch-up's cap.
    assertThat(batch.stopReason()).isEqualTo(ReprocessStopReason.TIME_BUDGET);
    assertThat(batch.delivered()).isEqualTo(1);
  }

  // U-ADM-07: no group is started at or after the deadline; nextGroup is the last one committed
  @Test
  void noGroupStartsOnceTheDeadlineIsReached() {
    fourCompletedGroups();
    queue.sendTime = Duration.ofSeconds(30);

    ReadmissionBatch batch =
        readmit.readmit(ReprocessDataset.NSDL, LABEL, null, NOW.plusSeconds(60));

    assertThat(batch)
        .isEqualTo(
            new ReadmissionBatch(
                false,
                group("B"),
                ReprocessStopReason.TIME_BUDGET,
                new ReadmissionCounts(2, 0, 0, 0),
                0,
                0));
    assertThat(jobs.locked).containsExactly(group("A"), group("B"));
  }

  // U-ADM-07: a deadline already passed starts nothing and keeps the cursor
  @Test
  void deadlineAlreadyPassedStartsNoGroup() {
    fourCompletedGroups();

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, group("A"), NOW);

    assertThat(batch.stopReason()).isEqualTo(ReprocessStopReason.TIME_BUDGET);
    assertThat(batch.nextGroup()).isEqualTo(group("A"));
    assertThat(jobs.locked).isEmpty();
  }

  // U-ADM-07: a lock wait reaching lock_timeout on the third group rolls it back
  @Test
  void lockTimeoutStopsTheBatchBeforeTheGroup() {
    fourCompletedGroups();
    jobs.lockFailures.put("isin:INE000000C01", new CannotAcquireLockException("lock_timeout"));

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch)
        .isEqualTo(
            new ReadmissionBatch(
                false,
                group("B"),
                ReprocessStopReason.LOCK_TIMEOUT,
                new ReadmissionCounts(2, 0, 0, 0),
                0,
                0));
    assertThat(jobs.inserted).hasSize(2);
    assertThat(calls).endsWith("begin", "lock", "rollback");
  }

  // U-ADM-07: any other temporary database failure in a group rolls it back
  @ParameterizedTest
  @ValueSource(
      strings = {
        "transient",
        "query timeout",
        "resource failure",
        "recoverable",
        "no transaction",
        "rollback failed"
      })
  void temporaryDatabaseFailureStopsTheBatchBeforeTheGroup(String kind) {
    fourCompletedGroups();
    jobs.candidateFailures.put("isin:INE000000C01", temporaryFailure(kind));

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.stopReason()).isEqualTo(ReprocessStopReason.DATABASE_ERROR);
    assertThat(batch.nextGroup()).isEqualTo(group("B"));
    assertThat(batch.counts()).isEqualTo(new ReadmissionCounts(2, 0, 0, 0));
    assertThat(jobs.inserted).hasSize(2);
    assertThat(calls).endsWith("rollback");
  }

  // U-ADM-07: a failure reading what is still pending after a commit keeps that group committed
  @Test
  void failureCheckingTheSendAfterCommitResumesAfterThatGroup() {
    fourCompletedGroups();
    events.readFailure = new TransientDataAccessResourceException("connection reset");

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.stopReason()).isEqualTo(ReprocessStopReason.DATABASE_ERROR);
    assertThat(batch.nextGroup()).isEqualTo(group("A"));
    assertThat(batch.counts()).isEqualTo(new ReadmissionCounts(1, 0, 0, 0));
  }

  // U-ADM-07: a temporary failure during the catch-up keeps the given cursor
  @Test
  void temporaryFailureDuringTheCatchUpKeepsTheCursor() {
    jobs.dispatchReadFailure = new QueryTimeoutException("statement timeout");

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, group("B"), deadline());

    assertThat(batch)
        .isEqualTo(
            new ReadmissionBatch(
                false,
                group("B"),
                ReprocessStopReason.DATABASE_ERROR,
                ReadmissionCounts.NONE,
                0,
                0));
  }

  // U-ADM-07 (D-3b1 review R2): a database failure after catch-up sends keeps their count
  @Test
  void databaseFailureDuringTheCatchUpKeepsTheEventsAlreadyDelivered() {
    reprocessJobPending("INE000000A01");
    reprocessJobPending("INE000000B01");
    reprocessJobPending("INE000000C01");
    events.deliveriesBeforeFailure = 2;

    ReadmissionBatch batch = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(batch.stopReason()).isEqualTo(ReprocessStopReason.DATABASE_ERROR);
    assertThat(batch.delivered()).isEqualTo(2);
  }

  // U-ADM-07 (LLD 25.6): ReadmittedJobs per committed group, skipped included
  @Test
  void everyCommittedGroupRecordsReadmittedJobs() {
    fourCompletedGroups();
    jobs.nsdl("run_e1", "INE000000E01", JobStatus.QUEUED, NSDL_V4, YESTERDAY);

    countsOf(ReprocessDataset.NSDL, LABEL, null);

    assertThat(metrics.of(Metric.READMITTED_JOBS))
        .extracting(RecordedMetrics.Recorded::dimensions)
        .containsExactly(
            readmitted("ADMITTED"),
            readmitted("ADMITTED"),
            readmitted("ADMITTED"),
            readmitted("ADMITTED"),
            readmitted("SKIPPED"));
  }

  // U-ADM-07 (LLD 23.8): a metric that cannot be recorded does not stop the batch
  @Test
  void metricFailureDoesNotStopTheBatch() {
    fourCompletedGroups();
    metrics.failEveryWrite();

    assertThat(countsOf(ReprocessDataset.NSDL, LABEL, null))
        .isEqualTo(new ReadmissionCounts(4, 0, 0, 0));
  }

  // U-ADM-07 (LLD 25.6): a send failing after commit, and one failing in the catch-up, each warn
  // with the job; admitted groups log their jobs; no line holds the label
  @Test
  void failedSendsWarnWithTheirJobAndNoLineHoldsTheLabel() {
    final Row[] originals = fourCompletedGroups();
    queue.acceptBeforeDown = 0;
    ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> log =
        new ch.qos.logback.core.read.ListAppender<>();
    ch.qos.logback.classic.Logger logger =
        (ch.qos.logback.classic.Logger)
            org.slf4j.LoggerFactory.getLogger(ReadmissionTelemetry.class);
    log.start();
    logger.addAppender(log);
    try {
      readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());
      readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());
    } finally {
      logger.detachAppender(log);
    }

    String job = jobs.reprocessJobOf(originals[0]).id.toString();
    assertThat(log.list)
        .extracting(e -> e.getFormattedMessage() + " jobId=" + e.getMDCPropertyMap().get("jobId"))
        .containsExactly(
            "Stored job readmitted, originalJobId="
                + originals[0].id
                + ", dataset=NSDL, outcome=ADMITTED jobId="
                + job,
            "Reprocess event not sent jobId=" + job,
            "Reprocess event not sent jobId=" + job);
    assertThat(log.list)
        .extracting(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
        .noneMatch(line -> line.contains(LABEL.value()));
  }

  private static Map<String, String> readmitted(String outcome) {
    return Map.of("Dataset", "urn:bond-platform:dataset:nsdl-security", "Outcome", outcome);
  }

  // U-ADM-07: a programming error fails the invocation
  @Test
  void programmingErrorFailsTheInvocation() {
    fourCompletedGroups();
    jobs.candidateFailures.put("isin:INE000000B01", new IllegalStateException("defect"));

    assertThatIllegalStateException()
        .isThrownBy(() -> readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline()))
        .withMessage("defect");
  }

  // U-ADM-07: a commit whose connection is lost leaves its job queued and its event unsent; on
  // resume the group is SKIPPED by step 4 and the catch-up sends the event
  @Test
  void commitWithLostConnectionIsSkippedOnResumeAndItsEventSent() {
    final Row original =
        jobs.nsdl("run_a1", "INE000000A01", JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    transactions.loseConnectionAfterNextCommit = true;

    ReadmissionBatch lost = readmit.readmit(ReprocessDataset.NSDL, LABEL, null, deadline());

    assertThat(lost)
        .isEqualTo(
            new ReadmissionBatch(
                false, null, ReprocessStopReason.DATABASE_ERROR, ReadmissionCounts.NONE, 0, 0));
    assertThat(queue.sent).isEmpty();
    assertThat(events.pending).hasSize(1);

    ReadmissionBatch resumed =
        readmit.readmit(ReprocessDataset.NSDL, LABEL, lost.nextGroup(), deadline());

    assertThat(resumed)
        .isEqualTo(new ReadmissionBatch(true, null, null, new ReadmissionCounts(0, 0, 0, 1), 0, 1));
    assertThat(queue.sent)
        .extracting(OutboxEvent::payloadJson)
        .containsExactly(payloadOf(jobs.reprocessJobOf(original)));
    assertThat(jobs.inserted).hasSize(1);
  }

  // U-ADM-07: stopReason is null exactly when the batch is done
  @Test
  void stopReasonIsGivenExactlyWhenNotDone() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ReadmissionBatch(
                    true, null, ReprocessStopReason.TIME_BUDGET, ReadmissionCounts.NONE, 0, 0));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ReadmissionBatch(false, null, null, ReadmissionCounts.NONE, 0, 0));
  }

  private Instant deadline() {
    return NOW.plus(BUDGET);
  }

  private static OrderingGroup group(String letter) {
    return new OrderingGroup("isin:INE000000" + letter + "01");
  }

  /** Stores completed v4 jobs in groups A to D and returns them in that order. */
  private Row[] fourCompletedGroups() {
    return "ABCD"
        .chars()
        .mapToObj(
            letter ->
                jobs.nsdl(
                    "run_" + (char) letter + "1",
                    "INE000000" + (char) letter + "01",
                    JobStatus.COMPLETED,
                    NSDL_V4,
                    YESTERDAY))
        .toArray(Row[]::new);
  }

  /** Stores a completed job and this label's queued reprocess job with its pending event. */
  private Row reprocessJobPending(String isin) {
    Row original = jobs.nsdl("run_" + isin, isin, JobStatus.COMPLETED, NSDL_V4, YESTERDAY);
    Row job = jobs.add(reprocessJob(original, LABEL));
    events.pendingFor(job);
    return job;
  }

  /** Stores a queued live job with its pending event, behind everything in its group. */
  private Row liveJobPending(String isin) {
    Row live = jobs.nsdl("run_live_" + jobs.rows.size(), isin, JobStatus.QUEUED, NSDL_V6, NOW);
    events.pendingFor(live);
    return live;
  }

  private static Row reprocessJob(Row original, ReprocessLabel label) {
    JobId id = new JobId(original.id);
    return new Row(
        UUID.randomUUID(),
        original.dataset,
        original.group,
        JobStatus.QUEUED,
        NSDL_V6,
        NOW,
        label.idempotencyKeyFor(id),
        label.eventIdFor(id),
        Map.of());
  }

  private UUID eventOf(Row job) {
    return events.pending.values().stream()
        .filter(event -> event.payloadJson().equals(payloadOf(job)))
        .map(OutboxEvent::id)
        .findFirst()
        .orElseThrow();
  }

  private static String payloadOf(Row job) {
    return "{\"jobId\":\"" + job.id + "\"}";
  }

  private static RuntimeException temporaryFailure(String kind) {
    return switch (kind) {
      case "transient" -> new TransientDataAccessResourceException("connection reset");
      case "query timeout" -> new QueryTimeoutException("statement timeout");
      case "resource failure" -> new DataAccessResourceFailureException("I/O error");
      case "recoverable" -> new RecoverableDataAccessException("connection lost");
      case "no transaction" -> new CannotCreateTransactionException("no connection");
      default -> new TransactionSystemException("JDBC rollback failed");
    };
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
    @Nullable Outbox outbox;
    final Map<String, RuntimeException> lockFailures = new HashMap<>();
    final Map<String, RuntimeException> candidateFailures = new HashMap<>();
    @Nullable RuntimeException dispatchReadFailure;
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

    /** Returns the job this test's label admitted for {@code original}. */
    Row reprocessJobOf(Row original) {
      String key = LABEL.idempotencyKeyFor(new JobId(original.id));
      return rows.stream().filter(row -> row.key.equals(key)).findFirst().orElseThrow();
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
      RuntimeException failure = lockFailures.get(group.value());
      if (failure != null) {
        throw failure;
      }
      locked.add(group);
    }

    @Override
    public List<OrderingGroup> findGroupsWithPendingDispatch(String keyPrefix, int limit) {
      if (dispatchReadFailure != null) {
        throw dispatchReadFailure;
      }
      Outbox events = Objects.requireNonNull(outbox);
      return events.pending.values().stream()
          .filter(event -> event.destination() == OutboxDestination.FILE_PROCESSING)
          .filter(
              event ->
                  rows.stream()
                      .anyMatch(
                          row ->
                              row.group.value().equals(event.messageGroup())
                                  && row.key.startsWith(keyPrefix)))
          .map(event -> new OrderingGroup(Objects.requireNonNull(event.messageGroup())))
          .distinct()
          .sorted(Comparator.comparing(OrderingGroup::value))
          .limit(limit)
          .toList();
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
      RuntimeException failure = candidateFailures.get(group.value());
      if (failure != null) {
        throw failure;
      }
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

  /**
   * Runs each callback as one transaction, recording where it begins, commits or rolls back, and
   * delivering its events after the commit as the delivering outbox store does.
   */
  private static final class RecordingTransactions implements TransactionOperations {

    private final List<String> calls;
    private final Runnable afterCommit;

    /** When set, the next commit succeeds but its connection is lost: the caller sees a failure. */
    boolean loseConnectionAfterNextCommit;

    RecordingTransactions(List<String> calls, Runnable afterCommit) {
      this.calls = calls;
      this.afterCommit = afterCommit;
    }

    @Override
    public <T> T execute(TransactionCallback<T> action) {
      calls.add("begin");
      T result;
      try {
        result = action.doInTransaction(new SimpleTransactionStatus());
      } catch (RuntimeException e) {
        calls.add("rollback");
        throw e;
      }
      calls.add("commit");
      if (loseConnectionAfterNextCommit) {
        loseConnectionAfterNextCommit = false;
        throw new DataAccessResourceFailureException("connection lost after commit");
      }
      afterCommit.run();
      return result;
    }
  }

  /** The outbox table in memory: pending events by identity, in the order they were recorded. */
  private static final class Outbox implements OutboxEventStore, OutboxDeliveryStore {

    final Map<UUID, OutboxEvent> pending = new LinkedHashMap<>();
    private final List<NewOutboxEvent> appended;
    private final List<String> calls;
    private final List<UUID> uncommitted = new ArrayList<>();
    @Nullable RuntimeException readFailure;
    int deliveriesBeforeFailure = Integer.MAX_VALUE;

    Outbox(List<NewOutboxEvent> appended, List<String> calls) {
      this.appended = appended;
      this.calls = calls;
    }

    @Override
    public void append(NewOutboxEvent event) {
      calls.add("outbox");
      appended.add(event);
      store(event);
      uncommitted.add(event.id());
    }

    void store(NewOutboxEvent event) {
      pending.put(
          event.id(),
          new OutboxEvent(
              event.id(),
              event.destination(),
              event.messageGroup(),
              event.orderingKey(),
              event.payloadJson(),
              0,
              event.createdAt()));
    }

    /** Returns, and forgets, the events recorded since the last commit. */
    List<UUID> committed() {
      List<UUID> ids = List.copyOf(uncommitted);
      uncommitted.clear();
      return ids;
    }

    /** Records a pending dispatch event of a stored job, as its admission would have. */
    UUID pendingFor(Row row) {
      UUID id = UUID.randomUUID();
      store(
          new NewOutboxEvent(
              id,
              OutboxDestination.FILE_PROCESSING,
              row.group.value(),
              row.sequence,
              "{\"jobId\":\"" + row.id + "\"}",
              NOW));
      return id;
    }

    @Override
    public List<OutboxEvent> findPending(Collection<UUID> ids) {
      if (readFailure != null) {
        throw readFailure;
      }
      return ids.stream().filter(pending::containsKey).map(pending::get).toList();
    }

    @Override
    public List<OutboxEvent> findPendingOfGroup(
        OutboxDestination destination, String group, int limit) {
      return pending.values().stream()
          .filter(event -> event.destination() == destination)
          .filter(event -> group.equals(event.messageGroup()))
          .sorted(Comparator.comparing(event -> Objects.requireNonNull(event.orderingKey())))
          .limit(limit)
          .toList();
    }

    @Override
    public List<OutboxEvent> findDueGroupHeads(Instant now, int limit) {
      throw new UnsupportedOperationException("the reprocess command does not sweep");
    }

    @Override
    public boolean hasOlderPending(OutboxEvent event) {
      return pending.values().stream()
          .anyMatch(
              other ->
                  other.destination() == event.destination()
                      && Objects.equals(other.messageGroup(), event.messageGroup())
                      && Objects.requireNonNull(other.orderingKey())
                          < Objects.requireNonNull(event.orderingKey()));
    }

    @Override
    public void markDelivered(UUID id, Instant deliveredAt) {
      if (deliveriesBeforeFailure-- == 0) {
        throw new TransientDataAccessResourceException("connection reset");
      }
      pending.remove(id);
    }

    @Override
    public void recordFailedAttempt(
        UUID id, int failedAttempts, Instant nextAttemptAt, String error) {
      OutboxEvent event = Objects.requireNonNull(pending.get(id));
      pending.put(
          id,
          new OutboxEvent(
              id,
              event.destination(),
              event.messageGroup(),
              event.orderingKey(),
              event.payloadJson(),
              failedAttempts,
              event.createdAt()));
    }
  }

  /** The job queue: records each send, refuses sends while down, and can make each take time. */
  private static final class Queue implements QueuePublisher {

    final List<OutboxEvent> sent = new ArrayList<>();
    private final List<String> calls;
    private final MutableClock clock;
    int acceptBeforeDown = Integer.MAX_VALUE;
    final Set<UUID> refused = new HashSet<>();
    Duration sendTime = Duration.ZERO;

    Queue(List<String> calls, MutableClock clock) {
      this.calls = calls;
      this.clock = clock;
    }

    @Override
    public void publish(OutboxEvent event) {
      calls.add("send");
      clock.advance(sendTime);
      if (sent.size() >= acceptBeforeDown || refused.contains(event.id())) {
        throw new QueuePublishException("queue down", new IllegalStateException());
      }
      sent.add(event);
    }
  }

  /** A clock the test moves forward. */
  private static final class MutableClock extends Clock {

    private Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
