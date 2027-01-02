package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Test case U-SCR-63 (decision 0038): reading the stored schedule repair. */
class StoredScheduleRepairsTest {

  private static final Isin ISIN = Isin.of("INE000000001");

  private final RecordedMetrics metrics = new RecordedMetrics();
  private final StoredScheduleRepairs repairs = new StoredScheduleRepairs(metrics);
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(StoredScheduleRepairs.class);

  @BeforeEach
  void capture() {
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void release() {
    logger.detachAppender(log);
  }

  @Test
  void nullIsNoRepairAndReadableValueIsRead() {
    assertThat(repairs.read(ISIN, null)).isEqualTo(new StoredScheduleRepairs.Read(null, false));
    StoredScheduleRepairs.Read read =
        repairs.read(
            ISIN,
            "{\"frequency\":1,\"mismatch\":{\"code\":\"LONG_PERIOD\",\"dueDate\":\"2027-01-05\"}}");

    assertThat(read.unreadable()).isFalse();
    assertThat(read.repair()).isNotNull();
    assertThat(metrics.all()).isEmpty();
    assertThat(log.list).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"not json secret", "[1]", "null", "{\"frequency\":\"secret\"}"})
  void unreadableValueIsWarnedByIsinOnlyAndCounted(String json) {
    assertThat(repairs.read(ISIN, json)).isEqualTo(new StoredScheduleRepairs.Read(null, true));

    assertThat(metrics.of(Metric.UNREADABLE_SCHEDULE_REPAIRS)).hasSize(1);
    ILoggingEvent event = log.list.getFirst();
    assertThat(event.getLevel()).isEqualTo(Level.WARN);
    assertThat(event.getFormattedMessage()).isEqualTo("Stored schedule repair unreadable");
    assertThat(event.getKeyValuePairs()).hasToString("[isin=\"INE000000001\"]");
    assertThat(event.getThrowableProxy()).isNull();
  }

  /** I-SCR-32's log and metric: many unreadable dates of one request are reported once. */
  @Test
  void unreadableValuesOfOneRequestAreReportedOnceWithTheirDates() {
    assertThat(repairs.readUnreported(null).unreadable()).isFalse();
    assertThat(repairs.readUnreported("not json secret").unreadable()).isTrue();
    repairs.reportUnreadable(ISIN, 0);
    assertThat(log.list).isEmpty();
    assertThat(metrics.all()).isEmpty();

    repairs.reportUnreadable(ISIN, 2);

    assertThat(metrics.of(Metric.UNREADABLE_SCHEDULE_REPAIRS))
        .containsExactly(
            new RecordedMetrics.Recorded(Metric.UNREADABLE_SCHEDULE_REPAIRS, 1, Map.of()));
    assertThat(log.list).hasSize(1);
    assertThat(log.list.getFirst().getFormattedMessage())
        .isEqualTo("Stored schedule repair unreadable");
    assertThat(log.list.getFirst().getKeyValuePairs())
        .hasToString("[isin=\"INE000000001\", dates=\"2\"]");
  }

  @Test
  void failingMetricNeverFailsTheRead() {
    metrics.failEveryWrite();

    assertThat(repairs.read(ISIN, "{}").unreadable()).isTrue();
    assertThat(log.list).hasSize(2);
  }
}
