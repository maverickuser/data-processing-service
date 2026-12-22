package com.bondplatform.dataprocessing.admission.application;

import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.outbox.domain.OutboxEvent;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The log lines and metric of a reprocess run's groups and sends (LLD section 25.6). No line holds
 * the label, the idempotency key, an ISIN outside the job's ID, or a source value. A failure to
 * record a metric is logged and ignored, as for every metric. Stateless.
 */
public class ReadmissionTelemetry {

  private static final Logger LOG = LoggerFactory.getLogger(ReadmissionTelemetry.class);

  /** The body the outbox sends for a queued job, {@code {"jobId":"<uuid>"}}. */
  private static final Pattern JOB_PAYLOAD = Pattern.compile("\\{\"jobId\":\"([0-9a-f-]{36})\"}");

  private final Metrics metrics;

  /** Creates the telemetry. */
  public ReadmissionTelemetry(Metrics metrics) {
    this.metrics = metrics;
  }

  /**
   * Reports one group whose transaction committed: {@code Stored job readmitted} unless it was
   * skipped, and {@code ReadmittedJobs} always.
   *
   * @param job the new or existing reprocess job; {@code null} only when skipped
   * @param original the readmitted candidate; {@code null} only when skipped
   */
  public void groupCommitted(
      ReprocessDataset dataset,
      ReadmissionOutcome outcome,
      @Nullable JobId job,
      @Nullable JobId original) {
    if (outcome != ReadmissionOutcome.SKIPPED && job != null) {
      try (MDC.MDCCloseable scope = MDC.putCloseable("jobId", job.toString())) {
        LOG.info(
            "Stored job readmitted, originalJobId={}, dataset={}, outcome={}",
            original,
            dataset,
            outcome);
      }
    }
    try {
      metrics.record(
          Metric.READMITTED_JOBS,
          1,
          Map.of("Dataset", dataset.urn().value(), "Outcome", outcome.name()));
    } catch (RuntimeException e) {
      LOG.warn(
          "Metric not recorded, metric={}, type={}",
          Metric.READMITTED_JOBS,
          e.getClass().getName());
    }
  }

  /** Reports a send that failed; its event stays pending. */
  public void eventNotSent(JobId job) {
    try (MDC.MDCCloseable scope = MDC.putCloseable("jobId", job.toString())) {
      LOG.warn("Reprocess event not sent");
    }
  }

  /** Reports a catch-up send that failed, naming the job its event dispatches when it has one. */
  public void eventNotSent(OutboxEvent event) {
    Matcher payload = JOB_PAYLOAD.matcher(event.payloadJson());
    if (payload.matches()) {
      eventNotSent(JobId.parse(payload.group(1)));
    } else {
      LOG.warn("Reprocess event not sent, eventId={}", event.id());
    }
  }
}
