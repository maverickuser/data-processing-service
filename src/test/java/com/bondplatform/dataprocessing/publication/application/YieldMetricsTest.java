package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts.Decision;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.publication.domain.YieldWrite;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics.Recorded;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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
}
