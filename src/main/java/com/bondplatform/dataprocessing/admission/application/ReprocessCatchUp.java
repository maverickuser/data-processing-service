package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.admission.domain.ReprocessStopReason;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.outbox.application.OutboxDeliveryStore;
import com.bondplatform.dataprocessing.outbox.application.OutboxDispatcher;
import com.bondplatform.dataprocessing.outbox.domain.OutboxDestination;
import com.bondplatform.dataprocessing.outbox.domain.OutboxEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.IntConsumer;
import org.jspecify.annotations.Nullable;

/**
 * Delivers what earlier reprocess invocations with a label left unsent (LLD section 25.3, "Catch-up
 * delivery").
 *
 * <p>It finds the ordering groups holding a job with the label's key and a pending {@code
 * FILE_PROCESSING} event, the label's own or one queued behind it, and, group by group in ascending
 * order, sends every pending {@code FILE_PROCESSING} event of the group in ordering-key order, due
 * or not: the label's own and those of live jobs admitted behind them. A failed send ends its
 * group; 500 sends or 60 seconds end the catch-up, like one sweep. {@code SECURITY_DETAILS} events
 * are never sent here. A time stop at the invocation's own deadline is {@code TIME_BUDGET}; one at
 * the catch-up's own limits is {@code CATCH_UP_LIMIT}.
 */
public class ReprocessCatchUp {

  /** The most sends one catch-up attempts. */
  static final int MAX_SENDS = 500;

  /** No send starts after this long. */
  static final Duration TIME_LIMIT = Duration.ofSeconds(60);

  private final IngestionRequestRepository requests;
  private final OutboxDeliveryStore deliveries;
  private final OutboxDispatcher dispatcher;
  private final ReadmissionTelemetry telemetry;
  private final Clock clock;

  /** Creates the catch-up. */
  public ReprocessCatchUp(
      IngestionRequestRepository requests,
      OutboxDeliveryStore deliveries,
      OutboxDispatcher dispatcher,
      ReadmissionTelemetry telemetry,
      Clock clock) {
    this.requests = requests;
    this.deliveries = deliveries;
    this.dispatcher = dispatcher;
    this.telemetry = telemetry;
    this.clock = clock;
  }

  /**
   * What one catch-up did.
   *
   * @param delivered how many events it delivered
   * @param stopReason {@code SEND_FAILED}, {@code CATCH_UP_LIMIT} or {@code TIME_BUDGET} when an
   *     event is left pending, otherwise {@code null}
   */
  public record Result(int delivered, @Nullable ReprocessStopReason stopReason) {}

  /**
   * Delivers the label's pending events and those queued behind them, starting no send after {@code
   * deadline} or the catch-up's own time limit, whichever comes first.
   *
   * @param onDelivered told of each delivered event at once, so a caller keeps the count of a
   *     catch-up that then fails
   */
  public Result deliver(ReprocessLabel label, Instant deadline, IntConsumer onDelivered) {
    Instant limit = clock.instant().plus(TIME_LIMIT);
    Instant end = limit.isBefore(deadline) ? limit : deadline;
    int sends = 0;
    int delivered = 0;
    boolean failed = false;
    // One group more than sends, so a group left over after the cap is noticed.
    for (OrderingGroup group :
        requests.findGroupsWithPendingDispatch(label.keyPrefix(), MAX_SENDS + 1)) {
      for (OutboxEvent event :
          deliveries.findPendingOfGroup(
              OutboxDestination.FILE_PROCESSING, group.value(), MAX_SENDS + 1 - sends)) {
        if (sends == MAX_SENDS || !clock.instant().isBefore(end)) {
          return new Result(delivered, limitReason(failed, sends, deadline, limit));
        }
        sends++;
        if (!dispatcher.deliver(event)) {
          telemetry.eventNotSent(event);
          failed = true;
          break;
        }
        delivered++;
        onDelivered.accept(1);
      }
    }
    return new Result(delivered, failed ? ReprocessStopReason.SEND_FAILED : null);
  }

  /** Why a catch-up stopped at a cap with an event still pending (LLD section 25.3). */
  private static ReprocessStopReason limitReason(
      boolean failed, int sends, Instant deadline, Instant limit) {
    if (failed) {
      return ReprocessStopReason.SEND_FAILED;
    }
    if (sends < MAX_SENDS && !deadline.isAfter(limit)) {
      return ReprocessStopReason.TIME_BUDGET;
    }
    return ReprocessStopReason.CATCH_UP_LIMIT;
  }
}
