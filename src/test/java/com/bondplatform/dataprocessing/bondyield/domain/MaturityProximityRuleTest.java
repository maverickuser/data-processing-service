package com.bondplatform.dataprocessing.bondyield.domain;

import static com.bondplatform.dataprocessing.bondyield.domain.YieldFixtures.date;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Test cases U-YLD-35 (the boundary) and U-YLD-36 (which figures change) of decision 0032. */
class MaturityProximityRuleTest {

  private static final LocalDate SETTLEMENT = date("2026-10-07");
  private static final YieldFigure SHOWN = YieldFigure.shown(new BigDecimal("0.3326"));
  private static final YieldFigure OUT = YieldFigure.outOfRange(new BigDecimal("0.91"));

  private static BondYieldRecord record(
      LocalDate settlement,
      @Nullable LocalDate redemption,
      YieldFigure xirr,
      YieldFigure street,
      YieldFigure vwap) {
    return new BondYieldRecord(
        Isin.of("INE000000001"),
        settlement.minusDays(1),
        "BSE",
        BondYieldCalculator.VERSION,
        settlement,
        null,
        null,
        null,
        null,
        null,
        xirr,
        street,
        vwap,
        PriceBasis.CLEAN,
        PriceBasisSource.DEFAULT,
        false,
        false,
        false,
        redemption,
        null,
        false);
  }

  private static BondYieldRecord daysBefore(
      int days, YieldFigure xirr, YieldFigure street, YieldFigure vwap) {
    return record(SETTLEMENT, SETTLEMENT.plusDays(days), xirr, street, vwap);
  }

  @Test
  void ninetyDaysBeforeTheFinalRedemptionNoShownFigureRemainsAndEachValueIsKept() {
    BondYieldRecord applied = MaturityProximityRule.applyTo(daysBefore(90, SHOWN, SHOWN, OUT));

    assertThat(applied.xirr()).isEqualTo(YieldFigure.tooCloseToMaturity(SHOWN.value()));
    assertThat(applied.streetYield()).isEqualTo(YieldFigure.tooCloseToMaturity(SHOWN.value()));
    assertThat(applied.vwapYield()).isEqualTo(YieldFigure.tooCloseToMaturity(OUT.value()));
  }

  @ParameterizedTest
  @CsvSource({"91", "92", "400"})
  void ninetyOneDaysOrMoreChangesNothing(int days) {
    BondYieldRecord record = daysBefore(days, SHOWN, SHOWN, OUT);

    assertThat(MaturityProximityRule.applyTo(record)).isSameAs(record);
  }

  @Test
  void daysAreExactCalendarDaysAcrossLeapDay() {
    // 90 days from 2027-12-31 is 2028-03-30 with 29 February inside; 91 days is 2028-03-31.
    LocalDate settlement = date("2027-12-31");

    assertThat(
            MaturityProximityRule.applyTo(
                    record(settlement, date("2028-03-30"), SHOWN, SHOWN, SHOWN))
                .xirr()
                .reason())
        .isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(
            MaturityProximityRule.applyTo(
                    record(settlement, date("2028-03-31"), SHOWN, SHOWN, SHOWN))
                .xirr())
        .isEqualTo(SHOWN);
  }

  @Test
  void outOfRangeWithoutValueBecomesTooCloseWithoutValue() {
    YieldFigure beyond = YieldFigure.absent(YieldReason.OUT_OF_RANGE);

    assertThat(MaturityProximityRule.applyTo(daysBefore(30, beyond, beyond, beyond)).xirr())
        .isEqualTo(YieldFigure.tooCloseToMaturity(null));
  }

  @ParameterizedTest
  @EnumSource(
      value = YieldReason.class,
      names = {
        "NO_PRICE",
        "MATURED",
        "NO_CASH_FLOWS",
        "MISSING_FUTURE_AMOUNTS",
        "INCONSISTENT_SCHEDULE",
        "IRREGULAR_SCHEDULE",
        "NOT_CONVERGED",
        "CALCULATION_ERROR"
      })
  void everyOtherReasonIsKeptEvenWithoutFinalRedemptionDate(YieldReason reason) {
    YieldFigure figure = YieldFigure.absent(reason);
    YieldFigure xirr =
        reason == YieldReason.IRREGULAR_SCHEDULE
            ? YieldFigure.absent(YieldReason.NO_PRICE)
            : figure;
    BondYieldRecord record = record(SETTLEMENT, null, xirr, figure, xirr);

    assertThat(MaturityProximityRule.applyTo(record)).isSameAs(record);
  }

  @Test
  void theThreeFiguresAreDecidedSeparately() {
    YieldFigure irregular = YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE);
    YieldFigure noPrice = YieldFigure.absent(YieldReason.NO_PRICE);

    BondYieldRecord applied =
        MaturityProximityRule.applyTo(daysBefore(30, SHOWN, irregular, noPrice));

    assertThat(applied.xirr().reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(applied.streetYield()).isEqualTo(irregular);
    assertThat(applied.vwapYield()).isEqualTo(noPrice);
  }

  @Test
  void computedFigureWithoutFinalRedemptionDateIsDefect() {
    BondYieldRecord record = record(SETTLEMENT, null, SHOWN, SHOWN, SHOWN);

    assertThatThrownBy(() -> MaturityProximityRule.applyTo(record))
        .isInstanceOf(IllegalStateException.class);
  }
}
