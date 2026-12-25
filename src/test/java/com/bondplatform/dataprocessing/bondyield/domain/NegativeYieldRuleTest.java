package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-YLD-49 (decision 0035): no negative yield is shown. */
class NegativeYieldRuleTest {

  private static final LocalDate SETTLEMENT = LocalDate.parse("2026-10-07");

  private static BondYieldRecord record(YieldFigure xirr, YieldFigure street, YieldFigure vwap) {
    return new BondYieldRecord(
        Isin.of("INE000000001"),
        SETTLEMENT.minusDays(1),
        "BSE",
        BondYieldCalculator.VERSION,
        SETTLEMENT,
        null,
        null,
        null,
        null,
        null,
        xirr,
        street,
        vwap,
        PriceBasis.CLEAN,
        PriceBasisSource.DEFAULT);
  }

  private static YieldFigure shown(String value) {
    return YieldFigure.shown(new BigDecimal(value));
  }

  @ParameterizedTest
  @ValueSource(strings = {"-0.000000000001", "-0.010000000000", "-0.050000000000"})
  void figureBelowZeroIsOutOfRangeAndKeepsItsValue(String value) {
    BondYieldRecord applied =
        NegativeYieldRule.applyTo(record(shown(value), shown(value), shown(value)));

    YieldFigure expected = YieldFigure.outOfRange(new BigDecimal(value));
    assertThat(applied.xirr()).isEqualTo(expected);
    assertThat(applied.streetYield()).isEqualTo(expected);
    assertThat(applied.vwapYield()).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.000000000000", "0.000000000001", "0.500000000000"})
  void zeroAndPositiveFiguresAreShownUnchanged(String value) {
    BondYieldRecord record = record(shown(value), shown(value), shown(value));

    assertThat(NegativeYieldRule.applyTo(record)).isSameAs(record);
  }

  @Test
  void eachFigureIsDecidedOnItsOwn() {
    BondYieldRecord first =
        NegativeYieldRule.applyTo(record(shown("-0.01"), shown("0.01"), shown("0.02")));
    BondYieldRecord second =
        NegativeYieldRule.applyTo(record(shown("0.01"), shown("-0.01"), shown("0.02")));
    BondYieldRecord third =
        NegativeYieldRule.applyTo(record(shown("0.01"), shown("0.02"), shown("-0.01")));

    assertThat(first.xirr().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(first.streetYield()).isEqualTo(shown("0.01"));
    assertThat(first.vwapYield()).isEqualTo(shown("0.02"));
    assertThat(second.streetYield().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(second.xirr()).isEqualTo(shown("0.01"));
    assertThat(third.vwapYield().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(third.xirr()).isEqualTo(shown("0.01"));
  }

  @ParameterizedTest
  @EnumSource(
      value = YieldReason.class,
      names = {"NO_PRICE", "NOT_CONVERGED", "OUT_OF_RANGE", "CALCULATION_ERROR"})
  void figureWithAnotherReasonIsKept(YieldReason reason) {
    YieldFigure absent = YieldFigure.absent(reason);
    BondYieldRecord record = record(absent, absent, absent);

    assertThat(NegativeYieldRule.applyTo(record)).isSameAs(record);
  }
}
