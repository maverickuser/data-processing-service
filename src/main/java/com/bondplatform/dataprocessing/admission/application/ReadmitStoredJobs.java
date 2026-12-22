package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.admission.domain.ReprocessStopReason;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.application.PinnedContracts;
import com.bondplatform.dataprocessing.contract.domain.ContractHash;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.domain.AcceptedRequest;
import com.bondplatform.dataprocessing.job.domain.JobStatus;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest.PinnedContractVersions;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredSubmission;
import com.bondplatform.dataprocessing.outbox.application.OutboxDeliveryStore;
import com.bondplatform.dataprocessing.outbox.application.OutboxEventStore;
import com.bondplatform.dataprocessing.shared.domain.CanonicalJson;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.supplier.IdSupplier;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Admits the stored jobs of one dataset again under the current contract versions, so the worker
 * reads their manifests and files again (LLD sections 25.2 and 25.3, decision 0026).
 *
 * <p>It walks the dataset's ordering groups in ascending order. Each group is decided and admitted
 * in its own transaction, under the group's admission lock, so it commits alone and a rerun or a
 * resumed run admits every remaining group once. The transactions must be read committed, like
 * {@link AdmitSubmission}'s, so the reads after the lock see every job committed before it. A new
 * job's dispatch event is recorded in that transaction and sent after it commits, as for a
 * submission.
 *
 * <p>An invocation first delivers what earlier invocations with its label left unsent ({@link
 * ReprocessCatchUp}) and admits nothing while any of it stays pending. It stops starting groups at
 * its deadline, after a send that failed after a commit, and after a lock timeout or another
 * temporary database failure, which roll back only the group in progress (LLD section 25.3). Any
 * other failure propagates. Each committed group is reported to {@link ReadmissionTelemetry}, and
 * so is each send that failed (LLD section 25.6).
 */
public class ReadmitStoredJobs {

  /** How many ordering groups are read at a time. */
  static final int GROUP_PAGE_SIZE = 100;

  /**
   * A candidate submitted longer ago than this may have expired files: the fetch service keeps them
   * 30 days, and one day is kept in hand for the bucket's asynchronous expiry.
   */
  static final Duration FILES_KEPT = Duration.ofDays(29);

  private final ContractRegistry contracts;
  private final IngestionRequestRepository requests;
  private final OutboxEventStore outbox;
  private final OutboxDeliveryStore deliveries;
  private final ReprocessCatchUp catchUp;
  private final ReadmissionTelemetry telemetry;
  private final TransactionOperations transactions;
  private final Clock clock;
  private final IdSupplier idSupplier;

  /** Creates the use case; {@code transactions} must run each callback read committed. */
  public ReadmitStoredJobs(
      ContractRegistry contracts,
      IngestionRequestRepository requests,
      OutboxEventStore outbox,
      OutboxDeliveryStore deliveries,
      ReprocessCatchUp catchUp,
      ReadmissionTelemetry telemetry,
      TransactionOperations transactions,
      Clock clock,
      IdSupplier idSupplier) {
    this.contracts = contracts;
    this.requests = requests;
    this.outbox = outbox;
    this.deliveries = deliveries;
    this.catchUp = catchUp;
    this.telemetry = telemetry;
    this.transactions = transactions;
    this.clock = clock;
    this.idSupplier = idSupplier;
  }

  /**
   * Delivers the label's pending events, then readmits the candidate of every ordering group of the
   * dataset after {@code afterGroup}, starting no group at or after {@code deadline}.
   *
   * @param afterGroup the last group already handled, or {@code null} to start at the first
   * @return what was done, and where and why it stopped
   */
  public ReadmissionBatch readmit(
      ReprocessDataset dataset,
      ReprocessLabel label,
      @Nullable OrderingGroup afterGroup,
      Instant deadline) {
    ReadmissionCounts counts = ReadmissionCounts.NONE;
    OrderingGroup cursor = afterGroup;
    AtomicInteger delivered = new AtomicInteger();
    try {
      ReprocessCatchUp.Result caughtUp = catchUp.deliver(label, deadline, delivered::addAndGet);
      if (caughtUp.stopReason() != null) {
        return stopped(cursor, caughtUp.stopReason(), counts, 0, delivered.get());
      }
      List<OrderingGroup> page;
      do {
        page = requests.findOrderingGroups(dataset.urn(), cursor, GROUP_PAGE_SIZE);
        for (OrderingGroup group : page) {
          if (!clock.instant().isBefore(deadline)) {
            return stopped(cursor, ReprocessStopReason.TIME_BUDGET, counts, 0, delivered.get());
          }
          Admission admission = admitGroup(dataset, label, group);
          counts = counts.plus(admission.outcome());
          cursor = group;
          telemetry.groupCommitted(
              dataset, admission.outcome(), admission.job(), admission.original());
          UUID event = admission.event();
          JobId job = admission.job();
          if (event != null && job != null && !deliveries.findPending(List.of(event)).isEmpty()) {
            telemetry.eventNotSent(job);
            return stopped(cursor, ReprocessStopReason.SEND_FAILED, counts, 1, delivered.get());
          }
        }
      } while (page.size() == GROUP_PAGE_SIZE);
      return new ReadmissionBatch(true, null, null, counts, 0, delivered.get());
    } catch (CannotAcquireLockException e) {
      return stopped(cursor, ReprocessStopReason.LOCK_TIMEOUT, counts, 0, delivered.get());
    } catch (TransientDataAccessException
        | DataAccessResourceFailureException
        | RecoverableDataAccessException
        | CannotCreateTransactionException
        | TransactionSystemException e) {
      // A lost connection fails the commit or the rollback (TransactionSystemException). One lost
      // at commit may have committed the group; the next invocation then skips it by step 4, and
      // its catch-up sends its event.
      return stopped(cursor, ReprocessStopReason.DATABASE_ERROR, counts, 0, delivered.get());
    }
  }

  private static ReadmissionBatch stopped(
      @Nullable OrderingGroup nextGroup,
      ReprocessStopReason reason,
      ReadmissionCounts counts,
      int unsent,
      int delivered) {
    return new ReadmissionBatch(false, nextGroup, reason, counts, unsent, delivered);
  }

  /**
   * Decides one ordering group and, when its candidate is to be readmitted, admits it, in one
   * transaction that first takes the group's admission lock.
   */
  public ReadmissionOutcome readmitGroup(
      ReprocessDataset dataset, ReprocessLabel label, OrderingGroup group) {
    return admitGroup(dataset, label, group).outcome();
  }

  private Admission admitGroup(
      ReprocessDataset dataset, ReprocessLabel label, OrderingGroup group) {
    return Objects.requireNonNull(
        transactions.execute(transaction -> decideAndAdmit(dataset, label, group)));
  }

  /**
   * A group's outcome; the reprocess job and its candidate unless skipped; and, when a job was
   * admitted, the ID of its dispatch event.
   */
  private record Admission(
      ReadmissionOutcome outcome,
      @Nullable JobId job,
      @Nullable JobId original,
      @Nullable UUID event) {

    static final Admission SKIPPED = new Admission(ReadmissionOutcome.SKIPPED, null, null, null);
  }

  private Admission decideAndAdmit(
      ReprocessDataset dataset, ReprocessLabel label, OrderingGroup group) {
    requests.lockOrderingGroup(group);
    Optional<StoredSubmission> found = requests.findLatestCompleted(dataset.urn(), group);
    if (found.isEmpty()) {
      return Admission.SKIPPED;
    }
    StoredSubmission candidate = found.get();
    PinnedContracts current = contracts.contractsFor(dataset.urn());
    Instant now = Instant.now(clock);
    if (candidate.sourceContract().equals(current.source().id())
        || candidate.submittedAt().isBefore(now.minus(FILES_KEPT))
        || requests.hasLaterJobNotFailed(dataset.urn(), group, candidate.acceptanceSequence())) {
      return Admission.SKIPPED;
    }
    NewIngestionRequest request = readmissionOf(candidate, label, current, now);
    Optional<Admission> earlier = earlierOutcome(request, candidate.id());
    if (earlier.isPresent()) {
      return earlier.get();
    }
    Optional<AcceptedRequest> stored = requests.insertIfAbsent(request);
    if (stored.isEmpty()) {
      // Something with the same key or event identity was committed after the lookup.
      return earlierOutcome(request, candidate.id())
          .orElseThrow(
              () -> new IllegalStateException("A readmission was neither stored nor found"));
    }
    UUID event = idSupplier.nextId();
    outbox.append(AdmitSubmission.dispatchEvent(event, stored.get()));
    return new Admission(ReadmissionOutcome.ADMITTED, stored.get().id(), candidate.id(), event);
  }

  /**
   * Returns the outcome of a job this label already admitted for the candidate, if any.
   *
   * @throws IllegalStateException if a job shares only the key or only the event identity, or two
   *     jobs share them: the identity was not given by this command
   */
  private Optional<Admission> earlierOutcome(NewIngestionRequest request, JobId original) {
    List<AcceptedRequest> found =
        requests.findByIdempotencyKeyOrEvent(
            request.idempotencyKey(), request.eventSource(), request.eventId());
    if (found.isEmpty()) {
      return Optional.empty();
    }
    AcceptedRequest existing = found.get(0);
    boolean sameReadmission =
        found.size() == 1
            && existing.idempotencyKey().equals(request.idempotencyKey())
            && existing.eventSource().equals(request.eventSource())
            && existing.eventId().equals(request.eventId());
    if (!sameReadmission) {
      // The message names no identity: both hold the owner's label (LLD section 25.6).
      throw new IllegalStateException("A reprocess identity is held by another job");
    }
    ReadmissionOutcome outcome =
        existing.status() == JobStatus.FAILED
            ? ReadmissionOutcome.PREVIOUSLY_FAILED
            : ReadmissionOutcome.ALREADY_ADMITTED;
    return Optional.of(new Admission(outcome, existing.id(), original, null));
  }

  /**
   * Returns the new request: the candidate's submission with the reprocess identity, pinned to the
   * current contracts and accepted now.
   */
  private NewIngestionRequest readmissionOf(
      StoredSubmission candidate, ReprocessLabel label, PinnedContracts current, Instant now) {
    String eventId = label.eventIdFor(candidate.id());
    // Only the event's own id changes; time and data stay the original's, so the worker's
    // manifest comparison passes as it did for the original.
    Map<String, Object> event = new LinkedHashMap<>(candidate.submissionEvent());
    event.put("id", eventId);
    String canonicalEvent = CanonicalJson.of(event);
    return new NewIngestionRequest(
        new JobId(idSupplier.nextId()),
        label.idempotencyKeyFor(candidate.id()),
        ContractHash.of(canonicalEvent.getBytes(StandardCharsets.UTF_8)),
        candidate.dataset(),
        candidate.subject(),
        candidate.orderingGroup(),
        candidate.eventSource(),
        eventId,
        candidate.runId(),
        candidate.inputsJson(),
        candidate.manifest(),
        candidate.datasetFingerprint(),
        canonicalEvent,
        new PinnedContractVersions(
            current.source().id(),
            current.sourceHash(),
            current.mapping().id(),
            current.mappingHash()),
        now);
  }
}
