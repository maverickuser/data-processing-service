package com.bondplatform.dataprocessing.shared.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Metrics for unit tests: keeps every value recorded, checking its dimensions as {@code EmfMetrics}
 * does, or fails every write once told to.
 */
public final class RecordedMetrics implements Metrics {

  /** One recorded value. */
  public record Recorded(Metric metric, long value, Map<String, String> dimensions) {}

  private final List<Recorded> recorded = new ArrayList<>();
  private boolean failing;

  @Override
  public synchronized void record(Metric metric, long value, Map<String, String> dimensions) {
    if (failing) {
      throw new IllegalStateException("metric write failed for INE000000A01");
    }
    if (!dimensions.keySet().equals(metric.dimensions())) {
      throw new IllegalArgumentException(metric + " recorded with " + dimensions.keySet());
    }
    recorded.add(new Recorded(metric, value, Map.copyOf(dimensions)));
  }

  /** Makes every later write throw. */
  public synchronized void failEveryWrite() {
    failing = true;
  }

  /** Returns the values recorded for a metric, in order. */
  public synchronized List<Recorded> of(Metric metric) {
    return recorded.stream().filter(value -> value.metric() == metric).toList();
  }

  /** Returns every value recorded, in order. */
  public synchronized List<Recorded> all() {
    return List.copyOf(recorded);
  }
}
