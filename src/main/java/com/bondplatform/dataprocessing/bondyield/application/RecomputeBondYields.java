package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recomputes the yield records of one bond when its NSDL inputs change (LLD sections 24.7 and
 * 24.8). The window is the bond's BSE summaries in the screener's twelve months before the latest
 * BSE trade date; older summaries keep their record until the next manual recompute.
 */
public class RecomputeBondYields implements SecurityYieldRecomputer {

  /** How long {@link #recomputeAll} waits for the security row's lock (LLD section 24.8). */
  static final Duration LOCK_TIMEOUT = Duration.ofSeconds(30);

  private static final Logger LOG = LoggerFactory.getLogger(RecomputeBondYields.class);

  /**
   * No bond has a decision until the price basis review is wired (task D-2b2), so every record is
   * {@code CLEAN}, {@code DEFAULT} (LLD section 26.5).
   */
  private static final Map<Isin, PriceBasisDecision> NO_DECISIONS = Map.of();

  private final BondYieldInputs inputs;
  private final BondYieldStore store;
  private final ContainedCalculation calculation;
  private final Clock clock;

  /** Creates the use case. */
  public RecomputeBondYields(
      BondYieldInputs inputs, BondYieldStore store, ContainedCalculation calculation, Clock clock) {
    this.inputs = inputs;
    this.store = store;
    this.calculation = calculation;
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
    List<BondYieldRecord> records = calculation.calculate(window, stored, NO_DECISIONS);
    store.upsert(records, now);
    YieldCounts counts = ContainedCalculation.countsOf(records);
    LOG.info(
        "Yields recomputed, isin={}, summaries={}, {}, durationMs={}",
        isin.value(),
        counts.total(),
        counts.logFields(),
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
    List<BondYieldRecord> records =
        calculation.calculate(summaries, inputs.inputsFor(List.of(isin)), NO_DECISIONS);
    store.upsert(records, now);
    return ContainedCalculation.countsOf(records);
  }
}
