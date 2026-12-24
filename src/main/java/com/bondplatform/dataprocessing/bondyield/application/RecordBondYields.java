package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.publication.application.SummaryYieldRecorder;
import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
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
 * publication's transaction, so summaries and yields commit or roll back together. After the
 * summaries are stored it reviews each bond's price basis and computes the file on the decisions in
 * force (LLD section 26.6); a basis change recomputes the bond's other days in the review, and
 * those records are counted with the file's. A record depends only on its summary, the bond's
 * inputs and the calculation version, so reprocessing a file writes identical figures (AC-3).
 */
public class RecordBondYields implements SummaryYieldRecorder {

  private static final Logger LOG = LoggerFactory.getLogger(RecordBondYields.class);
  private static final String BSE = "BSE";

  private final BondYieldInputs inputs;
  private final BondYieldStore store;
  private final ContainedCalculation calculation;
  private final ReviewPriceBases review;
  private final Clock clock;

  /** Creates the use case. */
  public RecordBondYields(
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
  public YieldCounts recordFor(List<DailyMarketSummary> summaries, Instant now) {
    final Instant started = clock.instant();
    List<YieldPrices> bse =
        summaries.stream().filter(RecordBondYields::isBse).map(RecordBondYields::pricesOf).toList();
    if (bse.isEmpty()) {
      return YieldCounts.none();
    }
    Set<Isin> isins = new LinkedHashSet<>();
    Set<LocalDate> fileDates = new HashSet<>();
    bse.forEach(
        prices -> {
          isins.add(prices.isin());
          fileDates.add(prices.tradeDate());
        });
    Map<Isin, YieldInputs> stored = inputs.inputsFor(isins);
    // The summaries are stored, so the file's own day is in each bond's evidence (LLD 26.6).
    PriceBasisReview reviewed = review.review(isins, stored, fileDates, now);
    List<BondYieldRecord> records = calculation.calculate(bse, stored, reviewed.decisions());
    store.upsert(records, now);
    YieldCounts counts = ContainedCalculation.countsOf(records).plus(reviewed.written());
    LOG.info(
        "Yields recorded, summaries={}, {}, {}, durationMs={}",
        counts.total(),
        counts.logFields(),
        counts.basis().logFields(),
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
