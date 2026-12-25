package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Records the yield metrics of a publication that has committed (LLD sections 23.8 and 24.9):
 * {@code YieldComputation} once per outcome that occurred and {@code YieldComputationDuration}
 * once, nothing of either for a publication that wrote no yield record; and {@code YieldPriceBasis}
 * once per basis and source pair in force and once per change of the write's price-basis review
 * (LLD section 26.8); then one {@code Schedule checked} line per bond with a schedule repair or
 * mismatch and {@code ScheduleRepairs} (section 28.6). A failure to record is logged and ignored,
 * as for every metric. Stateless.
 */
public class YieldMetrics {

  private static final Logger LOG = LoggerFactory.getLogger(YieldMetrics.class);
  private static final String TRIGGER = "Trigger";
  private static final String OUTCOME = "Outcome";
  private static final String BASIS = "Basis";
  private static final String SOURCE = "Source";
  private static final String CHANGE = "Change";

  /** What computed the records; the {@code Trigger} dimension's values. */
  public enum Trigger {
    /** The bhavcopy publication. */
    BHAVCOPY("bhavcopy"),
    /** The reported-trades publication, whose review recomputed a bond after a basis change. */
    ICDM("icdm"),
    /** The NSDL publication. */
    NSDL("nsdl"),
    /** The yield recompute function. */
    RECOMPUTE("recompute");

    private final String label;

    Trigger(String label) {
      this.label = label;
    }

    /** Returns the dimension value. */
    public String label() {
      return label;
    }
  }

  private final Metrics metrics;

  /** Creates the recorder. */
  public YieldMetrics(Metrics metrics) {
    this.metrics = metrics;
  }

  /**
   * Records the metrics of what a committed publication wrote.
   *
   * @param trigger what computed the records
   * @param write the counts and duration; no yield metric is recorded when it holds no record, and
   *     no price-basis metric when its review decided nothing
   */
  public void record(Trigger trigger, YieldWrite write) {
    PriceBasisCounts basis = write.counts().basis();
    basis
        .byDecision()
        .forEach(
            (decision, count) ->
                record(
                    Metric.YIELD_PRICE_BASIS,
                    count,
                    Map.of(
                        TRIGGER,
                        trigger.label(),
                        BASIS,
                        decision.basis(),
                        SOURCE,
                        decision.source())));
    basis
        .byChange()
        .forEach(
            (change, count) ->
                record(Metric.YIELD_PRICE_BASIS_CHANGE, count, Map.of(CHANGE, change)));
    write
        .counts()
        .scheduleChecks()
        .values()
        .forEach(
            check ->
                LOG.info(
                    "Schedule checked, isin={}, status={}, code={}",
                    check.isin(),
                    check.status(),
                    check.code()));
    if (write.counts().scheduleRepaired() > 0) {
      record(
          Metric.SCHEDULE_REPAIRS,
          write.counts().scheduleRepaired(),
          Map.of(TRIGGER, trigger.label()));
    }
    if (write.counts().total() == 0) {
      return;
    }
    write
        .counts()
        .byOutcome()
        .forEach(
            (outcome, count) ->
                record(
                    Metric.YIELD_COMPUTATION,
                    count,
                    Map.of(TRIGGER, trigger.label(), OUTCOME, outcome)));
    record(
        Metric.YIELD_COMPUTATION_DURATION,
        write.durationMillis(),
        Map.of(TRIGGER, trigger.label()));
  }

  private void record(Metric metric, long value, Map<String, String> dimensions) {
    try {
      metrics.record(metric, value, dimensions);
    } catch (RuntimeException e) {
      LOG.warn("Metric not recorded, metric={}, type={}", metric, e.getClass().getName());
    }
  }
}
