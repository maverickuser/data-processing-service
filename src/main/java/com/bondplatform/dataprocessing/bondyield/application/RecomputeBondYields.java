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

  private static final Logger LOG = LoggerFactory.getLogger(RecomputeBondYields.class);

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
    List<BondYieldRecord> records = calculation.calculate(window, stored);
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
}
