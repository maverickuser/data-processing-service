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
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-YLD-97 (decision 0041): the boundaries of the unknown price basis rule. */
class PriceBasisUnknownRuleTest {

  private static final BigDecimal COUPON = new BigDecimal("0.10");

  private static YieldFigure shown(String value) {
    return YieldFigure.shown(new BigDecimal(value));
  }

  private static BondYieldRecord record(
      PriceBasis basis,
      PriceBasisSource source,
      YieldFigure xirr,
      YieldFigure street,
      YieldFigure vwap) {
    return new BondYieldRecord(
        Isin.of("INE000000001"),
        LocalDate.parse("2026-10-05"),
        "BSE",
        BondYieldCalculator.VERSION,
        LocalDate.parse("2026-10-06"),
        null,
        null,
        null,
        null,
        null,
        xirr,
        street,
        vwap,
        basis,
        source);
  }

  private static BondYieldRecord all(String value) {
    return record(
        PriceBasis.CLEAN, PriceBasisSource.DEFAULT, shown(value), shown(value), shown(value));
  }

  // coupon 10%: the first gap is from the coupon down to the shown yield, the second from the shown
  // yield up to the DIRTY one, wherever that lies against the coupon
  @ParameterizedTest
  @CsvSource({
    "0.069999999999, 0.100000000000, true",
    "0.010000000000, 0.040000000001, true",
    "0.010000000000, 0.040000000000, false",
    "0.069999999999, 0.099999999999, false",
    "0.070000000000, 0.200000000000, false",
    "0.100000000000, 0.200000000000, false"
  })
  void hidesOnlyWhenBothGapsAreMoreThanThreePoints(String clean, String dirty, boolean hidden) {
    BondYieldRecord applied = PriceBasisUnknownRule.applyTo(all(clean), COUPON, all(dirty));

    YieldFigure expected =
        hidden ? YieldFigure.priceBasisUnknown(new BigDecimal(clean)) : shown(clean);
    assertThat(applied.xirr()).isEqualTo(expected);
    assertThat(applied.streetYield()).isEqualTo(expected);
    assertThat(applied.vwapYield()).isEqualTo(expected);
  }

  @Test
  void decidesEachFigureOnItsOwnAndKeepsOtherReasons() {
    YieldFigure tooClose = YieldFigure.tooCloseToMaturity(new BigDecimal("0.01"));
    BondYieldRecord clean =
        record(PriceBasis.CLEAN, PriceBasisSource.DEFAULT, shown("0.01"), tooClose, shown("0.01"));
    BondYieldRecord dirty =
        record(
            PriceBasis.DIRTY,
            PriceBasisSource.INFERRED,
            shown("0.20"),
            shown("0.20"),
            YieldFigure.outOfRange(new BigDecimal("0.60")));

    BondYieldRecord applied = PriceBasisUnknownRule.applyTo(clean, COUPON, dirty);

    assertThat(applied.xirr().reason()).isEqualTo(YieldReason.PRICE_BASIS_UNKNOWN);
    assertThat(applied.streetYield()).isEqualTo(tooClose);
    assertThat(applied.vwapYield()).isEqualTo(shown("0.01"));
  }

  @ParameterizedTest
  @CsvSource({"CLEAN, SOURCE", "CLEAN, INFERRED", "DIRTY, INFERRED", "DIRTY, SOURCE"})
  void appliesOnlyToCleanByDefault(PriceBasis basis, PriceBasisSource source) {
    BondYieldRecord record = record(basis, source, shown("0.01"), shown("0.01"), shown("0.01"));

    assertThat(PriceBasisUnknownRule.needsDirtyReading(record, COUPON)).isFalse();
    assertThat(PriceBasisUnknownRule.applyTo(record, COUPON, all("0.20"))).isSameAs(record);
  }

  @Test
  void needsCouponRate() {
    BondYieldRecord record = all("0.01");

    assertThat(PriceBasisUnknownRule.needsDirtyReading(record, null)).isFalse();
    assertThat(PriceBasisUnknownRule.applyTo(record, null, all("0.20"))).isSameAs(record);
  }
}
