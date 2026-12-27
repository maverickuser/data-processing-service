package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts.Decision;
import com.bondplatform.dataprocessing.publication.domain.ScheduleChecked;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics.Recorded;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;

/** U-YLD-13: the yield metrics, their dimensions and their failure handling. */
class YieldMetricsTest {

  private final RecordedMetrics recorded = new RecordedMetrics();
  private final YieldMetrics metrics = new YieldMetrics(recorded);

  @Test
  void recordsOneCountPerOutcomeAndTheDurationWithTheTrigger() {
    YieldWrite write =
        new YieldWrite(
            YieldCounts.of(List.of("AVAILABLE", "AVAILABLE", "CALCULATION_ERROR", "NO_PRICE")), 42);

    metrics.record(YieldMetrics.Trigger.BHAVCOPY, write);

    assertThat(recorded.all())
        .containsExactly(
            new Recorded(
                Metric.YIELD_COMPUTATION, 2, Map.of("Trigger", "bhavcopy", "Outcome", "AVAILABLE")),
            new Recorded(
                Metric.YIELD_COMPUTATION,
                1,
                Map.of("Trigger", "bhavcopy", "Outcome", "CALCULATION_ERROR")),
            new Recorded(
                Metric.YIELD_COMPUTATION, 1, Map.of("Trigger", "bhavcopy", "Outcome", "NO_PRICE")),
            new Recorded(Metric.YIELD_COMPUTATION_DURATION, 42, Map.of("Trigger", "bhavcopy")));
  }

  @ParameterizedTest
  @EnumSource(YieldMetrics.Trigger.class)
  void triggerIsTheLowerCaseDimensionValue(YieldMetrics.Trigger trigger) {
    metrics.record(trigger, new YieldWrite(YieldCounts.of(List.of("AVAILABLE")), 1));

    assertThat(recorded.of(Metric.YIELD_COMPUTATION_DURATION))
        .singleElement()
        .satisfies(
            value ->
                assertThat(value.dimensions())
                    .containsEntry("Trigger", trigger.name().toLowerCase(java.util.Locale.ROOT)));
  }

  @Test
  void recordsNothingWhenNoRecordWasWritten() {
    metrics.record(YieldMetrics.Trigger.NSDL, YieldWrite.NONE);

    assertThat(recorded.all()).isEmpty();
  }

  @Test
  void failureToRecordIsIgnored() {
    recorded.failEveryWrite();

    metrics.record(
        YieldMetrics.Trigger.NSDL, new YieldWrite(YieldCounts.of(List.of("AVAILABLE")), 3));

    assertThat(recorded.all()).isEmpty();
  }

  @Test
  void metricsCarryTheDimensionSetsOfTheDesign() {
    assertThat(Metric.YIELD_COMPUTATION.metricName()).isEqualTo("YieldComputation");
    assertThat(Metric.YIELD_COMPUTATION.unit()).isEqualTo("Count");
    assertThat(Metric.YIELD_COMPUTATION.dimensionSets())
        .containsExactly(List.of("Trigger", "Outcome"), List.of("Outcome"));
    assertThat(Metric.YIELD_COMPUTATION_DURATION.metricName())
        .isEqualTo("YieldComputationDuration");
    assertThat(Metric.YIELD_COMPUTATION_DURATION.unit()).isEqualTo("Milliseconds");
    assertThat(Metric.YIELD_COMPUTATION_DURATION.dimensionSets())
        .containsExactly(List.of("Trigger"));
  }

  // U-YLD-25: one YieldPriceBasis per pair in force with the trigger, and per change alone
  @Test
  void recordsThePriceBasisPerDecisionInForceAndPerChange() {
    PriceBasisCounts review =
        new PriceBasisCounts(
            Map.of(new Decision("DIRTY", "SOURCE"), 2, new Decision("CLEAN", "DEFAULT"), 3),
            Map.of("NEW", 4, "BASIS_CHANGED", 1),
            6);

    metrics.record(
        YieldMetrics.Trigger.ICDM,
        new YieldWrite(YieldCounts.of(List.of("AVAILABLE")).withBasis(review), 5));

    assertThat(recorded.all())
        .containsExactlyInAnyOrder(
            new Recorded(
                Metric.YIELD_PRICE_BASIS,
                2,
                Map.of("Trigger", "icdm", "Basis", "DIRTY", "Source", "SOURCE")),
            new Recorded(
                Metric.YIELD_PRICE_BASIS,
                3,
                Map.of("Trigger", "icdm", "Basis", "CLEAN", "Source", "DEFAULT")),
            new Recorded(Metric.YIELD_PRICE_BASIS_CHANGE, 4, Map.of("Change", "NEW")),
            new Recorded(Metric.YIELD_PRICE_BASIS_CHANGE, 1, Map.of("Change", "BASIS_CHANGED")),
            new Recorded(
                Metric.YIELD_COMPUTATION, 1, Map.of("Trigger", "icdm", "Outcome", "AVAILABLE")),
            new Recorded(Metric.YIELD_COMPUTATION_DURATION, 5, Map.of("Trigger", "icdm")));
  }

  // U-YLD-25: a review that recomputed nothing still records its decisions, and no yield metric
  @Test
  void recordsThePriceBasisWithoutAnyYieldRecord() {
    PriceBasisCounts review =
        new PriceBasisCounts(Map.of(new Decision("CLEAN", "SOURCE"), 1), Map.of("UNCHANGED", 1), 0);

    metrics.record(
        YieldMetrics.Trigger.ICDM, new YieldWrite(YieldCounts.none().withBasis(review), 0));

    assertThat(recorded.all())
        .extracting(Recorded::metric)
        .containsExactlyInAnyOrder(Metric.YIELD_PRICE_BASIS, Metric.YIELD_PRICE_BASIS_CHANGE);
  }

  @Test
  void priceBasisMetricIsOneNameWithTheDesignsDimensions() {
    assertThat(Metric.YIELD_PRICE_BASIS.metricName()).isEqualTo("YieldPriceBasis");
    assertThat(Metric.YIELD_PRICE_BASIS_CHANGE.metricName()).isEqualTo("YieldPriceBasis");
    assertThat(Metric.YIELD_PRICE_BASIS.unit()).isEqualTo("Count");
    assertThat(Metric.YIELD_PRICE_BASIS.dimensionSets())
        .containsExactly(List.of("Trigger", "Basis", "Source"));
    assertThat(Metric.YIELD_PRICE_BASIS_CHANGE.dimensionSets()).containsExactly(List.of("Change"));
  }

  // U-YLD-69: one Schedule checked line per bond and the ScheduleRepairs metric
  @Test
  void logsEachBondsScheduleCheckAndCountsTheRepairs() {
    ListAppender<ILoggingEvent> log = new ListAppender<>();
    Logger logger = (Logger) LoggerFactory.getLogger(YieldMetrics.class);
    log.start();
    logger.addAppender(log);
    YieldCounts counts =
        YieldCounts.of(List.of("AVAILABLE", "SCHEDULE_DIFFERS_FROM_TERMS"))
            .withSchedule(
                1,
                1,
                List.of(
                    new ScheduleChecked(
                        "INE000000001",
                        "REPAIRED",
                        "FINAL_COUPON_ADDED",
                        LocalDate.parse("2026-12-17")),
                    new ScheduleChecked(
                        "INE000000002",
                        "MISMATCH",
                        "COUPON_AMOUNT",
                        LocalDate.parse("2026-12-17"))));

    try {
      metrics.record(YieldMetrics.Trigger.RECOMPUTE, new YieldWrite(counts.plus(counts), 5));
    } finally {
      logger.detachAppender(log);
    }

    assertThat(log.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly(
            "Schedule checked, isin=INE000000001, status=REPAIRED, code=FINAL_COUPON_ADDED",
            "Schedule checked, isin=INE000000002, status=MISMATCH, code=COUPON_AMOUNT");
    assertThat(recorded.of(Metric.SCHEDULE_REPAIRS))
        .containsExactly(new Recorded(Metric.SCHEDULE_REPAIRS, 2, Map.of("Trigger", "recompute")));
    assertThat(Metric.SCHEDULE_REPAIRS.metricName()).isEqualTo("ScheduleRepairs");
    assertThat(Metric.SCHEDULE_REPAIRS.dimensionSets()).containsExactly(List.of("Trigger"));
  }
}
