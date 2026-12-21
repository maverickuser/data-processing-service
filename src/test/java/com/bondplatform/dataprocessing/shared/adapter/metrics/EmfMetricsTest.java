package com.bondplatform.dataprocessing.shared.adapter.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.bondplatform.dataprocessing.shared.application.Metric;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EmfMetricsTest {

  private static final Instant NOW = Instant.parse("2026-10-05T12:00:00Z");

  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final EmfMetrics metrics =
      new EmfMetrics(
          () -> new PrintStream(bytes, true, StandardCharsets.UTF_8),
          Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void writesOneEmbeddedMetricFormatLinePerValue() {
    metrics.record(
        Metric.JOB_OUTCOME, 1, Map.of("Outcome", "COMPLETED", "Dataset", "urn:x:dataset:bse"));

    String output = bytes.toString(StandardCharsets.UTF_8);
    assertThat(output).endsWith(System.lineSeparator()).doesNotContain("\n{");
    JsonNode line = JsonMapper.builder().build().readTree(output);
    JsonNode aws = line.get("_aws");
    assertThat(aws.get("Timestamp").asLong()).isEqualTo(NOW.toEpochMilli());
    JsonNode directive = aws.get("CloudWatchMetrics").get(0);
    assertThat(directive.get("Namespace").asString()).isEqualTo("BondPlatform/DataProcessing");
    assertThat(directive.get("Dimensions").toString())
        .isEqualTo("[[\"Dataset\",\"Outcome\"],[\"Outcome\"]]");
    assertThat(directive.get("Metrics")).hasSize(1);
    assertThat(directive.get("Metrics").get(0).get("Name").asString()).isEqualTo("JobOutcome");
    assertThat(directive.get("Metrics").get(0).get("Unit").asString()).isEqualTo("Count");
    assertThat(line.get("Dataset").asString()).isEqualTo("urn:x:dataset:bse");
    assertThat(line.get("Outcome").asString()).isEqualTo("COMPLETED");
    assertThat(line.get("JobOutcome").asLong()).isOne();
  }

  @Test
  void metricWithoutDimensionsHasOneEmptyDimensionSet() {
    metrics.record(Metric.OLDEST_PENDING_OUTBOX_AGE, 90, Map.of());

    JsonNode line = JsonMapper.builder().build().readTree(bytes.toString(StandardCharsets.UTF_8));
    assertThat(line.get("_aws").get("CloudWatchMetrics").get(0).get("Dimensions").toString())
        .isEqualTo("[[]]");
    assertThat(line.get("OldestPendingOutboxAge").asLong()).isEqualTo(90);
  }

  @Test
  void valueWithoutExactlyTheMetricsDimensionsIsRefusedAndNothingIsWritten() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> metrics.record(Metric.JOB_OUTCOME, 1, Map.of("Outcome", "FAILED")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> metrics.record(Metric.STUCK_JOBS_FAILED, 1, Map.of("Dataset", "urn:x")));
    assertThat(bytes.size()).isZero();
  }

  @Test
  void productionMetricsWriteToStandardOutput() {
    PrintStream original = System.out;
    System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
    try {
      new EmfMetrics(Clock.fixed(NOW, ZoneOffset.UTC))
          .record(Metric.STUCK_JOBS_FAILED, 0, Map.of());
    } finally {
      System.setOut(original);
    }

    assertThat(bytes.toString(StandardCharsets.UTF_8)).contains("\"StuckJobsFailed\":0");
  }

  @Test
  void durationIsPublishedByDatasetAndOverAllDatasets() {
    metrics.record(Metric.RUN_DURATION, 1500, Map.of("Dataset", "urn:x:dataset:bse"));

    JsonNode line = JsonMapper.builder().build().readTree(bytes.toString(StandardCharsets.UTF_8));
    assertThat(line.get("_aws").get("CloudWatchMetrics").get(0).get("Dimensions").toString())
        .isEqualTo("[[\"Dataset\"],[]]");
    assertThat(line.get("RunDuration").asLong()).isEqualTo(1500);
  }

  // U-YLD-13: YieldComputation is published by trigger and outcome and by outcome alone
  @Test
  void yieldComputationIsPublishedByTriggerAndOutcomeAndByOutcomeAlone() {
    metrics.record(
        Metric.YIELD_COMPUTATION, 2, Map.of("Trigger", "nsdl", "Outcome", "CALCULATION_ERROR"));
    metrics.record(Metric.YIELD_COMPUTATION_DURATION, 80, Map.of("Trigger", "nsdl"));

    List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
    JsonNode count = JsonMapper.builder().build().readTree(lines.get(0));
    assertThat(count.get("_aws").get("CloudWatchMetrics").get(0).get("Dimensions").toString())
        .isEqualTo("[[\"Trigger\",\"Outcome\"],[\"Outcome\"]]");
    assertThat(count.get("Outcome").asString()).isEqualTo("CALCULATION_ERROR");
    assertThat(count.get("YieldComputation").asLong()).isEqualTo(2);
    JsonNode duration = JsonMapper.builder().build().readTree(lines.get(1));
    assertThat(
            duration
                .get("_aws")
                .get("CloudWatchMetrics")
                .get(0)
                .get("Metrics")
                .get(0)
                .get("Unit")
                .asString())
        .isEqualTo("Milliseconds");
    assertThat(duration.get("YieldComputationDuration").asLong()).isEqualTo(80);
  }
}
