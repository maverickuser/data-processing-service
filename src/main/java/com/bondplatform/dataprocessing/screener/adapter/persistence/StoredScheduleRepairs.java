package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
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

  /** Reads one stored value, reporting an unreadable one; {@code null} is no repair. */
  Read read(Isin isin, @Nullable String json) {
    Read stored = readUnreported(json);
    if (stored.unreadable()) {
      report(LOG.atWarn().addKeyValue("isin", isin.value()));
    }
    return stored;
  }

  /**
   * Reads one of a bond's many stored values. The caller counts the unreadable ones and reports
   * them together with {@link #reportUnreadable}.
   */
  Read readUnreported(@Nullable String json) {
    if (json == null) {
      return new Read(null, false);
    }
    try {
      return new Read(ScheduleRepair.fromStored(JSON.readValue(json, Map.class)), false);
    } catch (JacksonException | IllegalArgumentException e) {
      return new Read(null, true);
    }
  }

  /**
   * Reports the unreadable values of one request: one warning and one count, however many trade
   * dates they are on (LLD section 20.13). No date means nothing to report.
   */
  void reportUnreadable(Isin isin, int dates) {
    if (dates > 0) {
      report(LOG.atWarn().addKeyValue("isin", isin.value()).addKeyValue("dates", dates));
    }
  }

  /** Logs without the parser's exception, whose message can quote the stored value. */
  private void report(LoggingEventBuilder warning) {
    warning.log("Stored schedule repair unreadable");
    try {
      metrics.record(Metric.UNREADABLE_SCHEDULE_REPAIRS, 1, Map.of());
    } catch (RuntimeException failure) {
      LOG.atWarn()
          .addKeyValue("metric", Metric.UNREADABLE_SCHEDULE_REPAIRS.metricName())
          .addKeyValue("exceptionClass", failure.getClass().getName())
          .log("Metric not recorded");
    }
  }

  /** A stored value: its repair, or that it could not be read. */
  record Read(@Nullable ScheduleRepair repair, boolean unreadable) {}
}
