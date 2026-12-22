package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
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
import org.jspecify.annotations.Nullable;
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
  private final TransactionOperations transactions;
  private final Clock clock;
  private final IdSupplier idSupplier;

  /** Creates the use case; {@code transactions} must run each callback read committed. */
  public ReadmitStoredJobs(
      ContractRegistry contracts,
      IngestionRequestRepository requests,
      OutboxEventStore outbox,
      TransactionOperations transactions,
      Clock clock,
      IdSupplier idSupplier) {
    this.contracts = contracts;
    this.requests = requests;
    this.outbox = outbox;
    this.transactions = transactions;
    this.clock = clock;
    this.idSupplier = idSupplier;
  }

  /**
   * Readmits the candidate of every ordering group of the dataset after {@code afterGroup}.
   *
   * @param afterGroup the last group already handled, or {@code null} to start at the first
   * @return how many groups had each outcome
   */
  public ReadmissionCounts readmit(
      ReprocessDataset dataset, ReprocessLabel label, @Nullable OrderingGroup afterGroup) {
    ReadmissionCounts counts = ReadmissionCounts.NONE;
    OrderingGroup cursor = afterGroup;
    List<OrderingGroup> page;
    do {
      page = requests.findOrderingGroups(dataset.urn(), cursor, GROUP_PAGE_SIZE);
      for (OrderingGroup group : page) {
        counts = counts.plus(readmitGroup(dataset, label, group));
        cursor = group;
      }
    } while (page.size() == GROUP_PAGE_SIZE);
    return counts;
  }

  /**
   * Decides one ordering group and, when its candidate is to be readmitted, admits it, in one
   * transaction that first takes the group's admission lock.
   */
  public ReadmissionOutcome readmitGroup(
      ReprocessDataset dataset, ReprocessLabel label, OrderingGroup group) {
    return Objects.requireNonNull(
        transactions.execute(transaction -> decideAndAdmit(dataset, label, group)));
  }

  private ReadmissionOutcome decideAndAdmit(
      ReprocessDataset dataset, ReprocessLabel label, OrderingGroup group) {
    requests.lockOrderingGroup(group);
    Optional<StoredSubmission> found = requests.findLatestCompleted(dataset.urn(), group);
    if (found.isEmpty()) {
      return ReadmissionOutcome.SKIPPED;
    }
    StoredSubmission candidate = found.get();
    PinnedContracts current = contracts.contractsFor(dataset.urn());
    Instant now = Instant.now(clock);
    if (candidate.sourceContract().equals(current.source().id())
        || candidate.submittedAt().isBefore(now.minus(FILES_KEPT))
        || requests.hasLaterJobNotFailed(dataset.urn(), group, candidate.acceptanceSequence())) {
      return ReadmissionOutcome.SKIPPED;
    }
    NewIngestionRequest request = readmissionOf(candidate, label, current, now);
    Optional<ReadmissionOutcome> earlier = earlierOutcome(request);
    if (earlier.isPresent()) {
      return earlier.get();
    }
    Optional<AcceptedRequest> stored = requests.insertIfAbsent(request);
    if (stored.isEmpty()) {
      // Something with the same key or event identity was committed after the lookup.
      return earlierOutcome(request)
          .orElseThrow(
              () -> new IllegalStateException("A readmission was neither stored nor found"));
    }
    outbox.append(AdmitSubmission.dispatchEvent(idSupplier.nextId(), stored.get()));
    return ReadmissionOutcome.ADMITTED;
  }

  /**
   * Returns the outcome of a job this label already admitted for the candidate, if any.
   *
   * @throws IllegalStateException if a job shares only the key or only the event identity, or two
   *     jobs share them: the identity was not given by this command
   */
  private Optional<ReadmissionOutcome> earlierOutcome(NewIngestionRequest request) {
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
    return Optional.of(
        existing.status() == JobStatus.FAILED
            ? ReadmissionOutcome.PREVIOUSLY_FAILED
            : ReadmissionOutcome.ALREADY_ADMITTED);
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
