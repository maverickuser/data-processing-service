package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.publication.application.SummaryYieldRecorder;
import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes one yield record for every BSE summary of a published bhavcopy, computed from the
 * summary's own prices and the bond's stored inputs (LLD section 24.7). It runs only inside the
 * publication's transaction, so summaries and yields commit or roll back together. A record depends
 * only on its summary, the bond's inputs and the calculation version, so reprocessing a file writes
 * identical figures (AC-3).
 */
public class RecordBondYields implements SummaryYieldRecorder {

  private static final Logger LOG = LoggerFactory.getLogger(RecordBondYields.class);
  private static final String BSE = "BSE";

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
  public RecordBondYields(
      BondYieldInputs inputs, BondYieldStore store, ContainedCalculation calculation, Clock clock) {
    this.inputs = inputs;
    this.store = store;
    this.calculation = calculation;
    this.clock = clock;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public YieldCounts recordFor(List<DailyMarketSummary> summaries, Instant now) {
    final Instant started = clock.instant();
    List<YieldPrices> bse =
        summaries.stream().filter(RecordBondYields::isBse).map(RecordBondYields::pricesOf).toList();
    if (bse.isEmpty()) {
      return YieldCounts.none();
    }
    Set<Isin> isins = new LinkedHashSet<>();
    bse.forEach(prices -> isins.add(prices.isin()));
    Map<Isin, YieldInputs> stored = inputs.inputsFor(isins);
    List<BondYieldRecord> records = calculation.calculate(bse, stored, NO_DECISIONS);
    store.upsert(records, now);
    YieldCounts counts = ContainedCalculation.countsOf(records);
    LOG.info(
        "Yields recorded, summaries={}, {}, durationMs={}",
        counts.total(),
        counts.logFields(),
        Duration.between(started, clock.instant()).toMillis());
    return counts;
  }

  private static boolean isBse(DailyMarketSummary summary) {
    return BSE.equals(summary.exchangeName().value());
  }

  private static YieldPrices pricesOf(DailyMarketSummary summary) {
    return new YieldPrices(
        summary.isin(),
        summary.tradeDate().value(),
        summary.exchangeName().value(),
        summary.closePrice(),
        summary.faceValue(),
        summary.tradedVolume(),
        summary.turnover());
  }
}
