package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.full;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.inputs;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.interest;
import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.partial;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Test cases U-YLD-02 (the reasons through the calculator, AC-6), U-YLD-07 (out of range and not
 * converged are never 0, an {@code ArithmeticException} spoils one figure only) and the VWAP rules
 * of LLD section 24.5, and U-YLD-19 (the price basis of section 24.4: clean and dirty prices per
 * basis, the figures solved on the dirty price, the basis and source stored, version 2). The
 * cash-flow rules themselves are in {@code YieldCashFlowsTest}.
 */
class BondYieldCalculatorTest {
  private static final BigDecimal MICRO = new BigDecimal("1E-12");

  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  /** A half-yearly 10% bond: allotted 15 Jul 2026, three coupons of 5, redeemed 15 Jan 2028. */
  private static YieldInputs bond() {
    return inputs(
        "2026-07-15",
        "2028-01-15",
        interest("2027-01-15", "5.00"),
        interest("2027-07-15", "5.00"),
        interest("2028-01-15", "5.00"),
        full("2028-01-15", "100.00"));
  }

  private static YieldPrices prices(
      @Nullable String close, @Nullable String volume, @Nullable String turnover) {
    return new YieldPrices(
        Isin.of("INE000000001"),
        date("2026-10-01"),
        "BSE",
        close == null ? null : new BigDecimal(close),
        new BigDecimal("100.00"),
        volume == null ? null : new BigInteger(volume),
        turnover == null ? null : new BigDecimal(turnover));
  }

  private BondYieldRecord calculate(@Nullable String close, YieldInputs inputs) {
    return calculator.calculate(
        prices(close, "1000", "100000.00"), inputs, PriceBasisDecision.cleanDefault());
  }

  private static void assertEveryFigure(BondYieldRecord stored, YieldReason reason) {
    for (YieldFigure figure :
        new YieldFigure[] {stored.xirr(), stored.streetYield(), stored.vwapYield()}) {
      assertThat(figure).isEqualTo(YieldFigure.absent(reason));
    }
  }

  @Test
  void computesEveryFigureAndStoresThePricesUsed() {
    BondYieldRecord stored = calculate("100.00", bond());

    assertThat(stored.calculationVersion()).isEqualTo(BondYieldCalculator.VERSION);
    assertThat(stored.settlementDate()).isEqualTo(date("2026-10-02"));
    assertThat(stored.cleanPrice()).isEqualByComparingTo("100.00");
    // 5.00 x 79 of the 184 days from 15 Jul 2026 to 15 Jan 2027
    assertThat(stored.accruedInterest()).isEqualByComparingTo("2.15");
    assertThat(stored.dirtyPrice()).isEqualByComparingTo("102.15");
    assertThat(stored.vwapPrice()).isEqualByComparingTo("100.00");
    assertThat(stored.streetYieldCompounding()).isEqualTo(StreetCompounding.HALF_YEARLY);
    assertThat(stored.xirr().reason()).isNull();
    assertThat(stored.xirr().value()).isBetween(new BigDecimal("0.09"), new BigDecimal("0.11"));
    assertThat(stored.streetYield().value())
        .isBetween(new BigDecimal("0.09"), new BigDecimal("0.11"));
    // the VWAP price equals the close price, so the two XIRRs are the same
    assertThat(stored.vwapYield()).isEqualTo(stored.xirr());
  }

  @Test
  void theSameInputsGiveIdenticalRecords() {
    assertThat(calculate("100.00", bond())).isEqualTo(calculate("100.00", bond()));
  }

  @Test
  void theVwapYieldUsesTurnoverOverVolumeRoundedHalfEvenToPaise() {
    BondYieldRecord cheap =
        calculator.calculate(
            prices("100.00", "1000", "98035.00"), bond(), PriceBasisDecision.cleanDefault());
    BondYieldRecord rounded =
        calculator.calculate(
            prices("100.00", "1000", "100025.00"), bond(), PriceBasisDecision.cleanDefault());

    assertThat(cheap.vwapPrice()).isEqualByComparingTo("98.04");
    assertThat(rounded.vwapPrice()).isEqualByComparingTo("100.02");
    assertThat(cheap.vwapYield().value()).isGreaterThan(cheap.xirr().value());
  }

  @Test
  void noUsableVolumeOrTurnoverIsNoPriceForTheVwapYieldOnly() {
    for (YieldPrices summary :
        new YieldPrices[] {
          prices("100.00", null, "100000.00"),
          prices("100.00", "0", "100000.00"),
          prices("100.00", "-5", "100000.00"),
          prices("100.00", "1000", null),
          prices("100.00", "1000", "-1.00"),
          prices("100.00", "1000", "0.00")
        }) {
      BondYieldRecord stored =
          calculator.calculate(summary, bond(), PriceBasisDecision.cleanDefault());

      assertThat(stored.vwapYield())
          .as("%s", summary)
          .isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
      assertThat(stored.xirr().value()).isNotNull();
    }
  }

  @Test
  void zeroTurnoverStoresVwapPriceOfZeroWithoutYield() {
    BondYieldRecord stored =
        calculator.calculate(
            prices("100.00", "1000", "0.00"), bond(), PriceBasisDecision.cleanDefault());

    assertThat(stored.vwapPrice()).isNotNull().isEqualByComparingTo("0.00");
    assertThat(stored.vwapYield()).isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
  }

  @Test
  void noClosePriceIsNoPriceForTheXirrAndStreetYieldButTheVwapYieldComputes() {
    for (@Nullable String close : new @Nullable String[] {null, "0.00", "-1.00"}) {
      BondYieldRecord stored = calculate(close, bond());

      assertThat(stored.xirr()).isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
      assertThat(stored.streetYield()).isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
      assertThat(stored.cleanPrice()).isNull();
      assertThat(stored.dirtyPrice()).isNull();
      assertThat(stored.accruedInterest()).isEqualByComparingTo("2.15");
      assertThat(stored.streetYieldCompounding()).isNull();
      assertThat(stored.vwapYield().value()).isNotNull();
    }
  }

  @Test
  void bondWithoutAnyPriceHasNoPriceNotNoCashFlows() {
    BondYieldRecord stored =
        calculator.calculate(
            prices(null, null, null), inputs(null, null), PriceBasisDecision.cleanDefault());

    assertEveryFigure(stored, YieldReason.NO_PRICE);
    assertThat(stored.accruedInterest()).isNull();
  }

  @Test
  void everyCashFlowReasonIsTheReasonOfEveryFigureAndNeverValue() {
    BondYieldRecord none = calculate("100.00", inputs("2026-07-15", "2028-01-15"));
    assertEveryFigure(none, YieldReason.NO_CASH_FLOWS);
    BondYieldRecord matured =
        calculate(
            "100.00",
            inputs(
                "2026-07-15",
                "2026-10-02",
                interest("2026-10-02", "5.00"),
                full("2026-10-02", "100.00")));
    assertEveryFigure(matured, YieldReason.MATURED);
    BondYieldRecord missing =
        calculate(
            "100.00",
            inputs(
                "2026-07-15",
                "2028-01-15",
                interest("2027-01-15", null),
                full("2028-01-15", "100.00")));
    assertEveryFigure(missing, YieldReason.MISSING_FUTURE_AMOUNTS);
    BondYieldRecord inconsistent =
        calculate(
            "100.00",
            inputs(
                "2026-07-15",
                "2028-01-15",
                interest("2027-01-15", "5.00"),
                interest("2028-01-15", "5.00")));
    assertEveryFigure(inconsistent, YieldReason.INCONSISTENT_SCHEDULE);

    for (BondYieldRecord stored : new BondYieldRecord[] {none, matured, missing, inconsistent}) {
      assertThat(stored.accruedInterest()).isNull();
      assertThat(stored.dirtyPrice()).isNull();
      assertThat(stored.streetYieldCompounding()).isNull();
    }
  }

  @Test
  void theFaceValueOfAnAmortisedBondIsTheBuyersOutstandingPrincipal() {
    // Issued at 100; 60 was repaid on 15 Apr 2026, so BSE's face value stepped down to 40, which
    // is what the kept redemptions (20 and 20) repay
    YieldInputs amortised =
        inputs(
            "2025-07-15",
            "2028-01-15",
            interest("2026-01-15", "3.00"),
            YieldFixtures.partial("2026-04-15", "60.00"),
            interest("2026-07-15", "3.00"),
            interest("2027-01-15", "2.00"),
            interest("2027-07-15", "2.00"),
            YieldFixtures.partial("2027-07-15", "20.00"),
            interest("2028-01-15", "1.00"),
            full("2028-01-15", "20.00"));

    BondYieldRecord stored =
        calculator.calculate(
            pricesWithFace("40.00", "40.00"), amortised, PriceBasisDecision.cleanDefault());

    assertThat(stored.xirr().reason()).isNull();
    assertThat(stored.xirr().value()).isBetween(new BigDecimal("0.08"), new BigDecimal("0.15"));
    // against the issue amount the same redemptions are 0.4 of the face value: a low total, but 60
    // was repaid, so the principal is published and the face stale: INCONSISTENT_SCHEDULE as in
    // version 2, not MISSING_FUTURE_AMOUNTS (LLD 24.3 step 5.5, PR #177 review R8)
    assertThat(
            calculator
                .calculate(
                    pricesWithFace("40.00", "100.00"), amortised, PriceBasisDecision.cleanDefault())
                .xirr())
        .isEqualTo(YieldFigure.absent(YieldReason.INCONSISTENT_SCHEDULE));
  }

  private static YieldPrices pricesWithFace(String close, String face) {
    return new YieldPrices(
        Isin.of("INE000000001"),
        date("2026-10-01"),
        "BSE",
        new BigDecimal(close),
        new BigDecimal(face),
        null,
        null);
  }

  @Test
  void irregularInterestDatesGiveNoStreetYieldAndNoCompoundingButTheXirrComputes() {
    YieldInputs irregular =
        inputs(
            "2026-06-01",
            "2027-09-05",
            interest("2026-12-01", "2.00"),
            interest("2027-01-20", "2.00"),
            interest("2027-09-05", "2.00"),
            full("2027-09-05", "100.00"));

    BondYieldRecord stored = calculate("99.00", irregular);

    assertThat(stored.streetYield()).isEqualTo(YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE));
    assertThat(stored.streetYieldCompounding()).isNull();
    assertThat(stored.xirr().value()).isNotNull();
    assertThat(stored.vwapYield().value()).isNotNull();
  }

  @Test
  void zeroCouponBondsAccrueNothingAndCompoundYearly() {
    YieldInputs zero = inputs("2026-07-15", "2029-08-20", full("2029-08-20", "100.00"));

    BondYieldRecord stored = calculate("72.40", zero);

    assertThat(stored.accruedInterest()).isEqualByComparingTo("0");
    assertThat(stored.dirtyPrice()).isEqualByComparingTo("72.40");
    assertThat(stored.streetYieldCompounding()).isEqualTo(StreetCompounding.YEARLY);
    assertThat(stored.xirr().value()).isBetween(new BigDecimal("0.10"), new BigDecimal("0.12"));
  }

  @Test
  void yieldAboveFiftyPercentIsStoredWithItsValueAndOutOfRange() {
    BondYieldRecord stored = calculate("60.00", bond());

    assertThat(stored.xirr().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(stored.xirr().value()).isGreaterThan(new BigDecimal("0.5"));
    assertThat(stored.streetYield().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(stored.streetYield().value()).isGreaterThan(new BigDecimal("0.5"));
  }

  @Test
  void rootBeyondTheBracketIsOutOfRangeWithoutValueNeverNotConverged() {
    BondYieldRecord above =
        calculator.calculate(prices("0.50", null, null), bond(), PriceBasisDecision.cleanDefault());
    BondYieldRecord below =
        calculator.calculate(
            prices("1000000000.00", null, null), bond(), PriceBasisDecision.cleanDefault());

    for (BondYieldRecord stored : new BondYieldRecord[] {above, below}) {
      assertThat(stored.xirr()).isEqualTo(YieldFigure.absent(YieldReason.OUT_OF_RANGE));
      assertThat(stored.streetYield()).isEqualTo(YieldFigure.absent(YieldReason.OUT_OF_RANGE));
    }
  }

  @Test
  void dirtyPriceOfZeroOrLessIsNotConvergedNotZero() {
    // An ex-interest trade: the 5 Oct coupon is the seller's, so the accrued interest is negative
    YieldInputs exInterest =
        inputs(
            "2026-04-05",
            "2027-04-05",
            YieldFixtures.flow(
                "Interest", "2026-10-05", "2026-10-01", "50.00", YieldFixtures.RECORDED),
            interest("2027-04-05", "50.00"),
            full("2027-04-05", "100.00"));

    BondYieldRecord stored =
        calculator.calculate(
            prices("0.50", null, null), exInterest, PriceBasisDecision.cleanDefault());

    assertThat(stored.accruedInterest()).isNegative();
    assertThat(stored.dirtyPrice()).isNegative();
    assertThat(stored.xirr()).isEqualTo(YieldFigure.absent(YieldReason.NOT_CONVERGED));
    assertThat(stored.streetYield()).isEqualTo(YieldFigure.absent(YieldReason.NOT_CONVERGED));
  }

  /**
   * Throws from the first logarithm of one figure's solve. Each solve starts by pricing the upper
   * end of the bracket, +1,000%, which takes the logarithm of 11 (XIRR) or 6 (half-yearly street
   * yield), and nothing else takes those: the figures run XIRR, street yield, VWAP yield.
   */
  private static final class FailingFigureMath extends DecimalMath {
    private final int failing;
    private final AtomicInteger solves = new AtomicInteger();

    FailingFigureMath(int failing) {
      this.failing = failing;
    }

    @Override
    public BigDecimal ln(BigDecimal x) {
      boolean startsSolve =
          x.compareTo(BigDecimal.valueOf(11)) == 0 || x.compareTo(BigDecimal.valueOf(6)) == 0;
      if (startsSolve && solves.getAndIncrement() == failing) {
        throw new ArithmeticException("injected");
      }
      return super.ln(x);
    }
  }

  @Test
  void anArithmeticExceptionInOneFigureLeavesTheOthersComputed() {
    BondYieldRecord healthy = calculate("100.00", bond());
    YieldFigure[] healthyFigures = {healthy.xirr(), healthy.streetYield(), healthy.vwapYield()};

    for (int failing = 0; failing < 3; failing++) {
      BondYieldCalculator injected =
          new BondYieldCalculator(new FailingFigureMath(failing), new YieldSolver());

      BondYieldRecord stored =
          injected.calculate(
              prices("100.00", "1000", "100000.00"), bond(), PriceBasisDecision.cleanDefault());

      YieldFigure[] figures = {stored.xirr(), stored.streetYield(), stored.vwapYield()};
      for (int figure = 0; figure < 3; figure++) {
        assertThat(figures[figure])
            .as("figure %d with figure %d failing", figure, failing)
            .isEqualTo(
                figure == failing
                    ? YieldFigure.absent(YieldReason.NOT_CONVERGED)
                    : healthyFigures[figure]);
      }
    }
  }

  @Test
  void shownYieldIsWithinTheRangeAndAtScaleTwelve() {
    BigDecimal xirr = Objects.requireNonNull(calculate("100.00", bond()).xirr().value());

    assertThat(YieldRange.isShown(xirr)).isTrue();
    assertThat(xirr.scale()).isEqualTo(12);
    assertThat(xirr.abs()).isGreaterThan(MICRO);
  }

  @Test
  void tradeOnFridaySettlesOnTheMonday() {
    YieldPrices friday =
        new YieldPrices(
            Isin.of("INE000000001"),
            LocalDate.parse("2026-10-02"),
            "BSE",
            new BigDecimal("100.00"),
            new BigDecimal("100.00"),
            null,
            null);

    assertThat(
            calculator
                .calculate(friday, bond(), PriceBasisDecision.cleanDefault())
                .settlementDate())
        .isEqualTo(date("2026-10-05"));
  }

  private static final PriceBasisDecision DIRTY =
      new PriceBasisDecision(PriceBasis.DIRTY, PriceBasisSource.SOURCE, null, 0, 3, 0, null, null);
  private static final PriceBasisDecision ACCRETED =
      new PriceBasisDecision(
          PriceBasis.ACCRETED, PriceBasisSource.INFERRED, date("2026-10-01"), 0, 0, 0, null, null);

  @Test
  void cleanBasisStoresTheCloseAsCleanAndAddsTheAccruedInterest() {
    BondYieldRecord stored = calculate("100.00", bond());

    assertThat(stored.calculationVersion()).isEqualTo(4);
    assertThat(stored.priceBasis()).isEqualTo(PriceBasis.CLEAN);
    assertThat(stored.priceBasisSource()).isEqualTo(PriceBasisSource.DEFAULT);
    assertThat(stored.cleanPrice()).isEqualByComparingTo("100.00");
    assertThat(stored.dirtyPrice()).isEqualByComparingTo("102.15");
  }

  @Test
  void dirtyBasisSolvesEveryFigureOnTheCloseAndTheVwapPriceAsTheyAre() {
    BondYieldRecord dirty =
        calculator.calculate(prices("102.15", "1000", "100000.00"), bond(), DIRTY);
    BondYieldRecord clean =
        calculator.calculate(
            prices("100.00", "1000", "97850.00"), bond(), PriceBasisDecision.cleanDefault());

    assertThat(dirty.priceBasis()).isEqualTo(PriceBasis.DIRTY);
    assertThat(dirty.priceBasisSource()).isEqualTo(PriceBasisSource.SOURCE);
    assertThat(dirty.accruedInterest()).isEqualByComparingTo("2.15");
    assertThat(dirty.dirtyPrice()).isEqualByComparingTo("102.15");
    assertThat(dirty.cleanPrice()).isEqualByComparingTo("100.00");
    assertThat(dirty.vwapPrice()).isEqualByComparingTo("100.00");
    // a dirty close of 102.15 is the clean close of 100.00 plus 2.15: the same yields
    assertThat(dirty.xirr()).isEqualTo(clean.xirr());
    assertThat(dirty.streetYield()).isEqualTo(clean.streetYield());
    // the VWAP price 100.00 is dirty too, as is the clean VWAP 97.85 plus 2.15
    assertThat(dirty.vwapYield()).isEqualTo(clean.vwapYield());
  }

  @Test
  void dirtyCloseBelowTheAccruedInterestStoresNoCleanPriceAndStillSolves() {
    BondYieldRecord stored = calculator.calculate(prices("2.00", null, null), bond(), DIRTY);

    assertThat(stored.cleanPrice()).isNull();
    assertThat(stored.accruedInterest()).isEqualByComparingTo("2.15");
    assertThat(stored.dirtyPrice()).isEqualByComparingTo("2.00");
    assertThat(stored.xirr().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(stored.streetYield().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
  }

  @Test
  void accretedBasisOfCumulativeBondStoresTheCloseAsBothPrices() {
    YieldInputs cumulative =
        inputs(
            "2020-01-15",
            "2028-01-15",
            interest("2021-01-15", "8.00"),
            interest("2028-01-15", "70.00"),
            full("2028-01-15", "100.00"));

    BondYieldRecord stored =
        calculator.calculate(prices("150.00", "10", "1500.00"), cumulative, ACCRETED);

    assertThat(stored.priceBasis()).isEqualTo(PriceBasis.ACCRETED);
    assertThat(stored.priceBasisSource()).isEqualTo(PriceBasisSource.INFERRED);
    assertThat(stored.accruedInterest()).isEqualByComparingTo("0");
    assertThat(stored.cleanPrice()).isEqualByComparingTo("150.00");
    assertThat(stored.dirtyPrice()).isEqualByComparingTo("150.00");
    assertThat(stored.streetYieldCompounding()).isEqualTo(StreetCompounding.YEARLY);
    assertThat(stored.xirr().reason()).isNull();
    assertThat(stored.vwapYield()).isEqualTo(stored.xirr());
  }

  @Test
  void dirtyBasisWithoutCashFlowsKeepsTheCloseAsDirtyAndNoCleanPrice() {
    BondYieldRecord stored =
        calculator.calculate(prices("100.00", null, null), inputs(null, null), DIRTY);

    assertThat(stored.accruedInterest()).isNull();
    assertThat(stored.cleanPrice()).isNull();
    assertThat(stored.dirtyPrice()).isEqualByComparingTo("100.00");
    assertThat(stored.xirr()).isEqualTo(YieldFigure.absent(YieldReason.NO_CASH_FLOWS));
    assertThat(stored.streetYield()).isEqualTo(YieldFigure.absent(YieldReason.NO_CASH_FLOWS));
  }

  @Test
  void dirtyBasisWithoutCloseUsesTheVwapPriceAsDirty() {
    BondYieldRecord stored = calculator.calculate(prices(null, "1000", "102150.00"), bond(), DIRTY);
    BondYieldRecord clean =
        calculator.calculate(
            prices(null, "1000", "100000.00"), bond(), PriceBasisDecision.cleanDefault());

    assertThat(stored.cleanPrice()).isNull();
    assertThat(stored.dirtyPrice()).isNull();
    assertThat(stored.xirr()).isEqualTo(YieldFigure.absent(YieldReason.NO_PRICE));
    assertThat(stored.vwapYield()).isEqualTo(clean.vwapYield());
  }

  // U-YLD-31 (decision 0031): version 3 and its record flags

  /** Two partial redemptions of 50 on a face value of 100, the second the final one. */
  private static YieldInputs partialOnly() {
    return inputs(
        "2026-07-15",
        "2028-01-15",
        interest("2027-01-15", "5.00"),
        YieldFixtures.partial("2027-01-15", "50.00"),
        interest("2028-01-15", "2.50"),
        YieldFixtures.partial("2028-01-15", "50.00"));
  }

  @Test
  void confirmedRecordIsVersionThreeAndPartialAsFinalWhateverItsOutcome() {
    BondYieldRecord available = calculate("99.00", partialOnly());
    BondYieldRecord outOfRange = calculate("20.00", partialOnly());

    assertThat(BondYieldCalculator.VERSION).isEqualTo(4);
    assertThat(available.calculationVersion()).isEqualTo(4);
    assertThat(available.xirr().reason()).isNull();
    assertThat(available.partialAsFinal()).isTrue();
    assertThat(outOfRange.xirr().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(outOfRange.partialAsFinal()).isTrue();
    assertThat(available.scaledAmounts()).isFalse();
    assertThat(available.lowRedemptionTotal()).isFalse();
    BondYieldRecord regular = calculate("99.00", bond());
    assertThat(regular.partialAsFinal()).isFalse();
    assertThat(regular.scaledAmounts()).isFalse();
    assertThat(regular.lowRedemptionTotal()).isFalse();
  }

  @Test
  void theFlagsComeFromTheVwapBuildWhenTheCloseBuiltNothing() {
    BondYieldRecord noClose = calculate(null, partialOnly());
    BondYieldRecord nothing =
        calculator.calculate(
            prices(null, null, null), partialOnly(), PriceBasisDecision.cleanDefault());

    assertThat(noClose.xirr().reason()).isEqualTo(YieldReason.NO_PRICE);
    assertThat(noClose.vwapYield().reason()).isNull();
    assertThat(noClose.partialAsFinal()).isTrue();
    assertThat(nothing.partialAsFinal()).isFalse();
  }

  @Test
  void lowRedemptionTotalIsMissingFutureAmountsOnEveryFigureAndFlagged() {
    // U-YLD-33 (AC-A1): the final "Full Redemption" holds only the last coupon
    BondYieldRecord low =
        calculate(
            "99.00",
            inputs(
                "2026-07-15",
                "2027-01-15",
                interest("2027-01-15", "5.00"),
                full("2027-01-15", "5.00")));

    assertEveryFigure(low, YieldReason.MISSING_FUTURE_AMOUNTS);
    assertThat(low.lowRedemptionTotal()).isTrue();
  }

  @Test
  void scaledRecordKeepsItsPricesAndFaceValue() {
    // U-YLD-32: k = 100; the record's prices are the summary's, the accrued interest per bond
    YieldInputs issueLevel =
        new YieldInputs(
            java.util.List.of(
                interest("2026-07-15", "500.00"),
                interest("2027-01-15", "500.00"),
                interest("2027-07-15", "500.00"),
                full("2027-07-15", "10000.00")),
            date("2026-01-15"),
            date("2027-07-15"),
            new BigDecimal("0.10"));
    BondYieldRecord scaled = calculate("99.00", issueLevel);

    assertThat(scaled.scaledAmounts()).isTrue();
    assertThat(scaled.xirr().reason()).isNull();
    assertThat(scaled.cleanPrice()).isEqualByComparingTo("99.00");
    assertThat(scaled.accruedInterest()).isEqualByComparingTo("2.15");
  }

  // U-YLD-37 (decision 0032): the record carries the kept final redemption's date
  @Test
  void theRecordCarriesTheFinalRedemptionDateTheFiguresWereBuiltOn() {
    assertThat(calculate("100.00", bond()).finalRedemptionDate()).isEqualTo(date("2028-01-15"));
    YieldInputs partialOnly =
        inputs(
            "2026-07-15",
            "2028-01-15",
            interest("2027-01-15", "5.00"),
            partial("2027-01-15", "50.00"),
            interest("2028-01-15", "2.50"),
            partial("2028-01-15", "50.00"));
    BondYieldRecord confirmed = calculate("100.00", partialOnly);
    assertThat(confirmed.partialAsFinal()).isTrue();
    assertThat(confirmed.finalRedemptionDate()).isEqualTo(date("2028-01-15"));
    BondYieldRecord refused = calculate("100.00", inputs("2026-07-15", "2028-01-15"));
    assertThat(refused.finalRedemptionDate()).isNull();
    BondYieldRecord vwapOnly =
        calculator.calculate(
            prices(null, "1000", "100000.00"), bond(), PriceBasisDecision.cleanDefault());
    assertThat(vwapOnly.finalRedemptionDate()).isEqualTo(date("2028-01-15"));
    assertThat(BondYieldCalculator.VERSION).isEqualTo(4);
  }
}
