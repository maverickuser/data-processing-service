package com.bondplatform.dataprocessing.admission.application;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.outbox.domain.OutboxDestination;
import com.bondplatform.dataprocessing.outbox.domain.OutboxEvent;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;

/** U-ADM-07 (LLD 25.6): the reprocess run's log lines and {@code ReadmittedJobs}. */
class ReadmissionTelemetryTest {

  private static final JobId JOB = new JobId(new UUID(0, 1));
  private static final JobId ORIGINAL = new JobId(new UUID(0, 2));

  private final RecordedMetrics metrics = new RecordedMetrics();
  private final ReadmissionTelemetry telemetry = new ReadmissionTelemetry(metrics);
  private final ListAppender<ILoggingEvent> log = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(ReadmissionTelemetry.class);

  @BeforeEach
  void attach() {
    log.start();
    logger.addAppender(log);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(log);
  }

  @ParameterizedTest
  @EnumSource(
      value = ReadmissionOutcome.class,
      names = {"ADMITTED", "ALREADY_ADMITTED", "PREVIOUSLY_FAILED"})
  void committedGroupLogsTheJobsAndRecordsTheMetric(ReadmissionOutcome outcome) {
    telemetry.groupCommitted(ReprocessDataset.BSE, outcome, JOB, ORIGINAL);

    assertThat(log.list).hasSize(1);
    ILoggingEvent line = log.list.get(0);
    assertThat(line.getLevel()).isEqualTo(Level.INFO);
    assertThat(line.getFormattedMessage())
        .isEqualTo(
            "Stored job readmitted, originalJobId="
                + ORIGINAL
                + ", dataset=BSE, outcome="
                + outcome)
        .doesNotContain("reprocess:");
    assertThat(line.getMDCPropertyMap()).containsEntry("jobId", JOB.toString());
    assertThat(metrics.of(Metric.READMITTED_JOBS))
        .containsExactly(
            new RecordedMetrics.Recorded(
                Metric.READMITTED_JOBS,
                1,
                Map.of(
                    "Dataset",
                    "urn:bond-platform:dataset:bse-debt-trades",
                    "Outcome",
                    outcome.name())));
  }

  @Test
  void skippedGroupLogsNothingButIsCounted() {
    telemetry.groupCommitted(ReprocessDataset.NSDL, ReadmissionOutcome.SKIPPED, null, null);

    assertThat(log.list).isEmpty();
    assertThat(metrics.of(Metric.READMITTED_JOBS)).hasSize(1);
  }

  @Test
  void metricFailureIsLoggedAndIgnored() {
    metrics.failEveryWrite();

    telemetry.groupCommitted(ReprocessDataset.NSDL, ReadmissionOutcome.SKIPPED, null, null);

    assertThat(log.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .containsExactly(
            "Metric not recorded, metric=READMITTED_JOBS, type=java.lang.IllegalStateException");
  }

  @Test
  void failedSendWarnsWithTheJobOnly() {
    telemetry.eventNotSent(JOB);

    ILoggingEvent line = log.list.get(0);
    assertThat(line.getLevel()).isEqualTo(Level.WARN);
    assertThat(line.getFormattedMessage()).isEqualTo("Reprocess event not sent");
    assertThat(line.getMDCPropertyMap()).containsEntry("jobId", JOB.toString());
  }

  @Test
  void failedCatchUpSendNamesTheJobOfItsPayload() {
    telemetry.eventNotSent(event("{\"jobId\":\"" + JOB + "\"}"));

    assertThat(log.list.get(0).getMDCPropertyMap()).containsEntry("jobId", JOB.toString());
  }

  @Test
  void failedCatchUpSendOfAnotherPayloadNamesTheEventOnly() {
    OutboxEvent other = event("{\"isin\":\"INE000000A01\"}");

    telemetry.eventNotSent(other);

    assertThat(log.list.get(0).getFormattedMessage())
        .isEqualTo("Reprocess event not sent, eventId=" + other.id())
        .doesNotContain("INE000000A01");
    assertThat(log.list.get(0).getMDCPropertyMap()).doesNotContainKey("jobId");
  }

  private static OutboxEvent event(String payload) {
    return new OutboxEvent(
        new UUID(0, 9),
        OutboxDestination.FILE_PROCESSING,
        "isin:INE000000A01",
        1L,
        payload,
        0,
        Instant.parse("2026-12-22T10:00:00Z"));
  }
}
