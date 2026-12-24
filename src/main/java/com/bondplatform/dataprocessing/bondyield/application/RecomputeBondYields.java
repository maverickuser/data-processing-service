package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.publication.application.SecurityYieldRecomputer;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recomputes the yield records of one bond when its NSDL inputs change (LLD sections 24.7 and
 * 24.8). The window is the bond's BSE summaries in the screener's twelve months before the latest
 * BSE trade date; older summaries keep their record until the next manual recompute. Both paths
 * review the bond's price basis first and compute on the decision in force (LLD section 26.6).
 */
public class RecomputeBondYields implements SecurityYieldRecomputer {

  /** How long {@link #recomputeAll} waits for the security row's lock (LLD section 24.8). */
  static final Duration LOCK_TIMEOUT = Duration.ofSeconds(30);

  private static final Logger LOG = LoggerFactory.getLogger(RecomputeBondYields.class);

  private final BondYieldInputs inputs;
  private final BondYieldStore store;
  private final ContainedCalculation calculation;
  private final ReviewPriceBases review;
  private final Clock clock;

  /** Creates the use case. */
  public RecomputeBondYields(
      BondYieldInputs inputs,
      BondYieldStore store,
      ContainedCalculation calculation,
      ReviewPriceBases review,
      Clock clock) {
    this.inputs = inputs;
    this.store = store;
    this.calculation = calculation;
    this.review = review;
    this.clock = clock;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public YieldCounts recomputeFor(Isin isin, Instant now) {
    final Instant started = clock.instant();
    Optional<LocalDate> anchor = inputs.anchorDate();
    if (anchor.isEmpty()) {
      return YieldCounts.none();
    }
    LocalDate from = VolumePeriod.TWELVE_MONTHS.windowStartExclusive(anchor.get());
    List<YieldPrices> window = inputs.bseSummaries(isin, from);
    if (window.isEmpty()) {
      return YieldCounts.none();
    }
    Map<Isin, YieldInputs> stored = inputs.inputsFor(List.of(isin));
    PriceBasisReview reviewed = review.review(List.of(isin), stored, Set.of(), now);
    YieldCounts counts = reviewed.written();
    if (!reviewed.basisChanged()) {
      // On a basis change the review recomputed every stored summary, the window included.
      List<BondYieldRecord> records = calculation.calculate(window, stored, reviewed.decisions());
      store.upsert(records, now);
      counts = ContainedCalculation.countsOf(records).plus(counts);
    }
    LOG.info(
        "Yields recomputed, isin={}, summaries={}, {}, {}, durationMs={}",
        isin.value(),
        counts.total(),
        counts.logFields(),
        counts.basis().logFields(),
        Duration.between(started, clock.instant()).toMillis());
    return counts;
  }

  /**
   * Recomputes every BSE summary of one bond, all dates, in one transaction of its own: sets the
   * lock timeout, locks the security row, reads, calculates and upserts. Its caller holds no
   * transaction, so the one pooled connection serves it.
   *
   * @param isin the bond
   * @param now the time stored as {@code computed_at}
   * @return the records written per headline outcome; none for a bond with no BSE summary
   * @throws RuntimeException the persistence layer's, such as a lock wait that reached the timeout
   *     (SQL state {@code 55P03}); the transaction is then rolled back
   */
  @Transactional
  public YieldCounts recomputeAll(Isin isin, Instant now) {
    store.limitLockWait(LOCK_TIMEOUT);
    store.lockSecurity(isin);
    List<YieldPrices> summaries = inputs.bseSummaries(isin, null);
    if (summaries.isEmpty()) {
      return YieldCounts.none();
    }
    Map<Isin, YieldInputs> stored = inputs.inputsFor(List.of(isin));
    // The run covers every date, so a basis change in the review recomputes nothing extra.
    Set<LocalDate> every = new HashSet<>();
    summaries.forEach(summary -> every.add(summary.tradeDate()));
    PriceBasisReview reviewed = review.review(List.of(isin), stored, every, now);
    List<BondYieldRecord> records = calculation.calculate(summaries, stored, reviewed.decisions());
    store.upsert(records, now);
    return ContainedCalculation.countsOf(records).withBasis(reviewed.counts());
  }
}
