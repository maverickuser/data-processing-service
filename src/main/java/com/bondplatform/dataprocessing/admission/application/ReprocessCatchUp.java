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
 * are never sent here.
 */
public class ReprocessCatchUp {

  /** The most sends one catch-up attempts. */
  static final int MAX_SENDS = 500;

  /** No send starts after this long. */
  static final Duration TIME_LIMIT = Duration.ofSeconds(60);

  private final IngestionRequestRepository requests;
  private final OutboxDeliveryStore deliveries;
  private final OutboxDispatcher dispatcher;
  private final Clock clock;

  /** Creates the catch-up. */
  public ReprocessCatchUp(
      IngestionRequestRepository requests,
      OutboxDeliveryStore deliveries,
      OutboxDispatcher dispatcher,
      Clock clock) {
    this.requests = requests;
    this.deliveries = deliveries;
    this.dispatcher = dispatcher;
    this.clock = clock;
  }

  /**
   * What one catch-up did.
   *
   * @param delivered how many events it delivered
   * @param stopReason {@code SEND_FAILED} or {@code CATCH_UP_LIMIT} when an event is left pending,
   *     otherwise {@code null}
   */
  public record Result(int delivered, @Nullable ReprocessStopReason stopReason) {}

  /**
   * Delivers the label's pending events and those queued behind them, starting no send after {@code
   * deadline} or the catch-up's own time limit, whichever comes first.
   */
  public Result deliver(ReprocessLabel label, Instant deadline) {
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
          return new Result(
              delivered,
              failed ? ReprocessStopReason.SEND_FAILED : ReprocessStopReason.CATCH_UP_LIMIT);
        }
        sends++;
        if (!dispatcher.deliver(event)) {
          failed = true;
          break;
        }
        delivered++;
      }
    }
    return new Result(delivered, failed ? ReprocessStopReason.SEND_FAILED : null);
  }
}
