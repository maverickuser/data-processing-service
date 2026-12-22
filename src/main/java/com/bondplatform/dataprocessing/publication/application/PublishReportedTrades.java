package com.bondplatform.dataprocessing.publication.application;

import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.job.domain.ClaimedJob;
import com.bondplatform.dataprocessing.job.domain.JobOutcome;
import com.bondplatform.dataprocessing.publication.domain.PriceBasisCounts;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes a completely evaluated reported-trades file (LLD section 26.1): its tracked rows, the
 * price-basis review of their bonds and the job's outcome commit together, or nothing does.
 *
 * <p>In one transaction it locks the file's ISINs that have a security, in ISIN order, upserts the
 * rows of those ISINs, asks the {@link PriceBasisReviewer} to review them, and finishes the job. A
 * row whose ISIN has no security is not published and is counted: this dataset never creates a
 * security and never requests details.
 */
public class PublishReportedTrades {

  private final ReportedTradeRepository trades;
  private final PriceBasisReviewer reviewer;
  private final JobCompletion completion;
  private final Clock clock;

  /** Creates the use case. */
  public PublishReportedTrades(
      ReportedTradeRepository trades,
      PriceBasisReviewer reviewer,
      JobCompletion completion,
      Clock clock) {
    this.trades = trades;
    this.reviewer = reviewer;
    this.completion = completion;
    this.clock = clock;
  }

  /**
   * Stores the file's tracked rows and finishes the job with {@code outcome}.
   *
   * @param job the attempt being finished
   * @param accepted the summaries of every accepted row, in file order, one per ISIN
   * @param outcome the job's final status, counts and error count
   * @return what was published, returned once the transaction has committed
   * @throws IllegalStateException if the job is not running this attempt; nothing is stored
   */
  @Transactional
  public PublishedReportedTrades publish(
      ClaimedJob job, List<ReportedTradeSummary> accepted, JobOutcome outcome) {
    Instant started = clock.instant();
    // PostgreSQL keeps microseconds, so the stored times equal this one.
    Instant now = started.truncatedTo(ChronoUnit.MICROS);
    Set<Isin> isins = new LinkedHashSet<>();
    accepted.forEach(summary -> isins.add(summary.isin()));
    List<Isin> tracked = trades.lockTracked(isins);
    Set<Isin> trackedSet = new HashSet<>(tracked);
    List<ReportedTradeSummary> published =
        accepted.stream().filter(summary -> trackedSet.contains(summary.isin())).toList();
    trades.upsertAll(published, now);
    PriceBasisCounts review = reviewer.reviewFor(tracked, now);
    completion.complete(job, outcome);
    long millis = Math.max(0, Duration.between(started, clock.instant()).toMillis());
    return new PublishedReportedTrades(
        published.size(), accepted.size() - published.size(), review, millis);
  }
}
