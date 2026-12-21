package com.bondplatform.dataprocessing.publication.application;

import static org.assertj.core.api.Assertions.assertThat;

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
}
