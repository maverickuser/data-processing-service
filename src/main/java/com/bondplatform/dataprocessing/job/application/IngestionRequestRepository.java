package com.bondplatform.dataprocessing.job.application;

import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.job.domain.AcceptedRequest;
import com.bondplatform.dataprocessing.job.domain.NewIngestionRequest;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.job.domain.StoredSubmission;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Stores ingestion requests. */
public interface IngestionRequestRepository {

  /**
   * Stores the request as {@code QUEUED} unless a request with the same idempotency key, or the
   * same event source and event ID, already exists.
   *
   * <p>The answer comes from the insert itself, so of two concurrent identical submissions exactly
   * one is told it was stored.
   *
   * @return the stored request with its acceptance sequence, or empty if one already existed
   */
  Optional<AcceptedRequest> insertIfAbsent(NewIngestionRequest request);

  /**
   * Makes the current transaction the only one admitting to this ordering group until it ends.
   *
   * <p>Acceptance sequence numbers are handed out at insert, not at commit. Taking turns per group
   * makes the order of the numbers the order of the commits, so a later request can never be queued
   * ahead of an earlier one in the same group.
   *
   * <p>The wait for a turn is bounded. From this call on, no lock wait in the transaction lasts
   * longer than a few seconds; one that does fails with a temporary data-access error, which the
   * caller may retry.
   */
  void lockOrderingGroup(OrderingGroup group);

  /**
   * Returns the requests that share the idempotency key or the event identity: none, one, or, when
   * a key and an event identity belong to different earlier submissions, two.
   */
  List<AcceptedRequest> findByIdempotencyKeyOrEvent(
      String idempotencyKey, String eventSource, String eventId);

  /**
   * Returns at most {@code limit} ordering groups holding a job of the dataset, in ascending text
   * order, after {@code after} when it is given.
   */
  List<OrderingGroup> findOrderingGroups(
      DatasetUrn dataset, @Nullable OrderingGroup after, int limit);

  /**
   * Returns the group's latest job of the dataset, by acceptance order, whose status is {@code
   * COMPLETED} or {@code COMPLETED_WITH_ERRORS}; jobs of other datasets in the group are ignored.
   */
  Optional<StoredSubmission> findLatestCompleted(DatasetUrn dataset, OrderingGroup group);

  /**
   * Returns whether the group holds a job of the dataset accepted after {@code acceptanceSequence}
   * whose status is anything but {@code FAILED}; jobs of other datasets are ignored.
   */
  boolean hasLaterJobNotFailed(DatasetUrn dataset, OrderingGroup group, long acceptanceSequence);

  /**
   * Returns at most {@code limit} ordering groups, in ascending byte order, holding a pending
   * {@code FILE_PROCESSING} outbox event and a job, in any state, whose idempotency key starts with
   * {@code keyPrefix}.
   */
  List<OrderingGroup> findGroupsWithPendingDispatch(String keyPrefix, int limit);
}
