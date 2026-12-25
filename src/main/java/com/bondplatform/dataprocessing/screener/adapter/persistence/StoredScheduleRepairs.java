package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@code security_yields.schedule_repair}. A value that cannot be read never fails a request
 * or a copy load: it is logged, counted and reported as unreadable (LLD section 28.4).
 */
final class StoredScheduleRepairs {

  private static final Logger LOG = LoggerFactory.getLogger(StoredScheduleRepairs.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Metrics metrics;

  StoredScheduleRepairs(Metrics metrics) {
    this.metrics = metrics;
  }

  /** Reads one stored value; {@code null} is no repair. */
  Read read(Isin isin, @Nullable String json) {
    if (json == null) {
      return new Read(null, false);
    }
    try {
      return new Read(ScheduleRepair.fromStored(JSON.readValue(json, Map.class)), false);
    } catch (JacksonException | IllegalArgumentException e) {
      // The ISIN only: the exception's message can quote the stored value
      LOG.atWarn().addKeyValue("isin", isin.value()).log("Stored schedule repair unreadable");
      try {
        metrics.record(Metric.UNREADABLE_SCHEDULE_REPAIRS, 1, Map.of());
      } catch (RuntimeException failure) {
        LOG.atWarn()
            .addKeyValue("metric", Metric.UNREADABLE_SCHEDULE_REPAIRS.metricName())
            .addKeyValue("exceptionClass", failure.getClass().getName())
            .log("Metric not recorded");
      }
      return new Read(null, true);
    }
  }

  /** A stored value: its repair, or that it could not be read. */
  record Read(@Nullable ScheduleRepair repair, boolean unreadable) {}
}
