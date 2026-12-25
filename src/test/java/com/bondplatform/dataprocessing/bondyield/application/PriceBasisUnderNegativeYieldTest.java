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
import com.bondplatform.dataprocessing.publication.domain.YieldCounts;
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
 * Test case U-YLD-49 (decision 0035): a negative yield is hidden in the stored record only; the
 * price basis is decided as before, though the {@code DIRTY} yield of the same close is not
 * negative (zero) and near enough to the coupon to be chosen if the rule were applied to the
 * decider.
 */
class PriceBasisUnderNegativeYieldTest {

  private static final LocalDate TRADE = LocalDate.parse("2026-10-06");
  private static final LocalDate SETTLEMENT = LocalDate.parse("2026-10-07");

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  /** 2% yearly on 1,000, its last coupon and redemption {@code days} after settlement. */
  private static YieldInputs bond(int days) {
    LocalDate last = SETTLEMENT.plusDays(days);
    return new YieldInputs(
        List.of(
            flow("Interest", last.minusYears(1), "20.00"),
            flow("Interest", last, "20.00"),
            flow("Full Redemption", last, "1000.00")),
        last.minusYears(2),
        last,
        new BigDecimal("0.02"));
  }

  private static StoredCashFlow flow(String type, LocalDate due, String amount) {
    return new StoredCashFlow(
        type, due, null, new BigDecimal(amount), null, Instant.parse("2026-01-01T00:00:00Z"));
  }

  private static YieldPrices prices(String close) {
    return new YieldPrices(
        Isin.of("INE000000001"),
        TRADE,
        "BSE",
        new BigDecimal(close),
        new BigDecimal("1000.00"),
        BigInteger.ONE,
        new BigDecimal(close));
  }

  private BondYieldRecord stored(int days, String close) {
    PriceBasisDecision decision =
        new PriceBasisDecider(calculator)
            .decide(
                bond(days),
                List.of(
                    new BasisEvidenceDay(
                        TRADE,
                        new BigDecimal(close),
                        new BigDecimal("1000.00"),
                        BigInteger.ONE,
                        BigInteger.ONE,
                        null)));
    assertThat(decision)
        .isEqualTo(
            new PriceBasisDecision(
                PriceBasis.CLEAN, PriceBasisSource.DEFAULT, TRADE, 0, 0, 0, null, null));
    return new ContainedCalculation(calculator)
        .calculate(
            List.of(prices(close)),
            Map.of(Isin.of("INE000000001"), bond(days)),
            Map.of(Isin.of("INE000000001"), decision))
        .getFirst();
  }

  // 180 days left and a clean price of 1,020: about -2.0% on CLEAN, zero on DIRTY.
  @Test
  void negativeYieldIsOutOfRangeAndTheBasisStaysClean() {
    assertThat(
            calculator
                .calculate(prices("1020.00"), bond(180), PriceBasisDecision.cleanDefault())
                .xirr()
                .reason())
        .as("the calculator, which the decider reads, still treats it as in range")
        .isNull();
    assertThat(
            calculator
                .calculate(
                    prices("1020.00"),
                    bond(180),
                    new PriceBasisDecision(
                        PriceBasis.DIRTY, PriceBasisSource.SOURCE, TRADE, 0, 0, 0, null, null))
                .xirr()
                .value())
        .as("the DIRTY reading of the same close is not negative")
        .isNotNegative();

    BondYieldRecord record = stored(180, "1020.00");

    assertThat(record.xirr().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(record.xirr().value()).isNegative().isGreaterThan(new BigDecimal("-0.05"));
    assertThat(record.vwapYield().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(record.calculationVersion()).isEqualTo(6);
    assertThat(ContainedCalculation.countsOf(List.of(record)).byOutcome())
        .isEqualTo(YieldCounts.of(List.of("OUT_OF_RANGE")).byOutcome());
  }

  @ParameterizedTest
  @CsvSource({"30, 1030.00", "90, 1030.00"})
  void tooCloseToMaturityKeepsPrecedence(int days, String close) {
    BondYieldRecord record = stored(days, close);

    assertThat(record.xirr().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(record.xirr().value()).isNegative();
  }
}
