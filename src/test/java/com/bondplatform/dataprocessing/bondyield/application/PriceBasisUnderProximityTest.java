package com.bondplatform.dataprocessing.bondyield.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-YLD-39 (AC-4) of decision 0032: a bond near its final redemption is decided as it was
 * before the proximity rule. The expected decisions are literals captured by running the decider
 * before that rule existed, so a change to the decider's input fails here rather than moving both
 * sides.
 */
class PriceBasisUnderProximityTest {

  /** A Tuesday, so the settlement date is the next day. */
  private static final LocalDate TRADE = LocalDate.parse("2026-10-06");

  private static final LocalDate SETTLEMENT = LocalDate.parse("2026-10-07");

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());
  private final PriceBasisDecider decider = new PriceBasisDecider(calculator);

  /** 10% yearly on 1,000, its last coupon and redemption {@code days} after settlement. */
  private static YieldInputs shortBond(int days) {
    LocalDate last = SETTLEMENT.plusDays(days);
    return new YieldInputs(
        List.of(
            flow("Interest", last.minusYears(1), "100.00"),
            flow("Interest", last, "100.00"),
            flow("Full Redemption", last, "1000.00")),
        last.minusYears(2),
        last,
        new BigDecimal("0.10"));
  }

  private static StoredCashFlow flow(String type, LocalDate due, String amount) {
    return new StoredCashFlow(
        type, due, null, new BigDecimal(amount), null, Instant.parse("2026-01-01T00:00:00Z"));
  }

  private static List<BasisEvidenceDay> oneDay(String close) {
    return List.of(
        new BasisEvidenceDay(
            TRADE,
            new BigDecimal(close),
            new BigDecimal("1000.00"),
            BigInteger.ONE,
            BigInteger.ONE,
            null));
  }

  // The CLEAN XIRR is out of range, the DIRTY one in range and near the coupon: step 5.
  @ParameterizedTest
  @CsvSource({"30, 1091.50", "60, 1083.00", "90, 1074.50"})
  void rangeStepStillDecidesShortDatedBondDirty(int days, String close) {
    assertThat(decider.decide(shortBond(days), oneDay(close)))
        .isEqualTo(
            new PriceBasisDecision(
                PriceBasis.DIRTY, PriceBasisSource.INFERRED, TRADE, 0, 0, 0, null, null));
  }

  // The CLEAN XIRR is shown: nothing decides.
  @ParameterizedTest
  @CsvSource({"30, 1000.00", "60, 999.00", "90, 999.00"})
  void shortDatedBondWithShownCleanYieldStaysCleanByDefault(int days, String close) {
    assertThat(decider.decide(shortBond(days), oneDay(close)))
        .isEqualTo(
            new PriceBasisDecision(
                PriceBasis.CLEAN, PriceBasisSource.DEFAULT, TRADE, 0, 0, 0, null, null));
  }

  // The step 5 bond is still DIRTY, and the record stored on that decision shows no yield.
  @Test
  void theStoredRecordOfRangeStepBondIsTooCloseToMaturity() {
    YieldPrices prices =
        new YieldPrices(
            Isin.of("INE000000001"),
            TRADE,
            "BSE",
            new BigDecimal("1091.50"),
            new BigDecimal("1000.00"),
            null,
            null);
    PriceBasisDecision decision = decider.decide(shortBond(30), oneDay("1091.50"));

    BondYieldRecord stored =
        new ContainedCalculation(calculator)
            .calculate(
                List.of(prices),
                Map.of(prices.isin(), shortBond(30)),
                Map.of(prices.isin(), decision))
            .getFirst();

    assertThat(stored.priceBasis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(stored.xirr().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(stored.xirr().value()).isNotNull();
    assertThat(
            calculator
                .calculate(prices, shortBond(30), PriceBasisDecision.cleanDefault())
                .xirr()
                .reason())
        .as("on CLEAN the range rule alone refuses it, so step 5 is what decided")
        .isEqualTo(YieldReason.OUT_OF_RANGE);
  }
}
