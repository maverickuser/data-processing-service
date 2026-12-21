package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.domain.PresentValue.Evaluation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Test case U-YLD-05, the present value: the sum, its slope, the guess and the argument checks of
 * {@link StreetPresentValue} (LLD sections 24.5 and 24.6).
 */
class StreetPresentValueTest {
  private final DecimalMath math = new DecimalMath();

  private static List<BigDecimal> list(String... values) {
    return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
  }

  @Test
  void valuesWholeAndFractionalPeriodsAtOneRate() {
    StreetPresentValue pv =
        new StreetPresentValue(
            math, StreetCompounding.HALF_YEARLY, list("2.5", "102.5"), list("0.5", "1.5"));

    Evaluation at = pv.evaluate(new BigDecimal("0.05"));

    // 2.5 / 1.025^0.5 + 102.5 / 1.025^1.5
    BigDecimal expected =
        new BigDecimal("2.5")
            .divide(new BigDecimal("1.012422359"), 9, java.math.RoundingMode.HALF_EVEN)
            .add(
                new BigDecimal("102.5")
                    .divide(new BigDecimal("1.037733418"), 9, java.math.RoundingMode.HALF_EVEN));
    assertThat(at.value().subtract(expected).abs()).isLessThan(new BigDecimal("1E-6"));
  }

  @Test
  void slopeMatchesFiniteDifference() {
    StreetPresentValue pv =
        new StreetPresentValue(
            math, StreetCompounding.QUARTERLY, list("1", "1", "101"), list("0.3", "1.3", "2.3"));
    BigDecimal rate = new BigDecimal("0.08");
    BigDecimal step = new BigDecimal("1E-8");

    BigDecimal up = pv.evaluate(rate.add(step)).value();
    BigDecimal down = pv.evaluate(rate.subtract(step)).value();
    BigDecimal numeric =
        up.subtract(down).divide(step.multiply(BigDecimal.TWO), DecimalMath.SUM_CONTEXT);

    assertThat(pv.evaluate(rate).slope().subtract(numeric).abs())
        .isLessThan(new BigDecimal("1E-6"));
    assertThat(pv.evaluate(rate).slope().signum()).isNegative();
  }

  @Test
  void fallsAsTheRateRises() {
    StreetPresentValue pv =
        new StreetPresentValue(math, StreetCompounding.YEARLY, list("110"), list("1.5"));

    assertThat(pv.evaluate(new BigDecimal("0.10")).value())
        .isGreaterThan(pv.evaluate(new BigDecimal("0.11")).value());
  }

  @Test
  void rejectsMismatchedEmptyAndUnorderedPeriods() {
    assertThatThrownBy(() -> new StreetPresentValue(math, StreetCompounding.YEARLY, list(), list()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new StreetPresentValue(math, StreetCompounding.YEARLY, list("1"), list("1", "2")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new StreetPresentValue(
                    math, StreetCompounding.YEARLY, list("1", "1"), list("2", "1")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new StreetPresentValue(math, StreetCompounding.YEARLY, list("1"), list("0")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void guessIsTheCashWeightedYieldInTheCompounding() {
    StreetPresentValue pv =
        new StreetPresentValue(math, StreetCompounding.HALF_YEARLY, list("105"), list("2"));

    // 105 for 100 over one year (2 periods): r0 = 5%, y = 2 * (1.05^0.5 - 1)
    assertThat(pv.guess(BigDecimal.valueOf(100)).subtract(new BigDecimal("0.04939015319")).abs())
        .isLessThan(new BigDecimal("1E-9"));
  }

  @Test
  void guessIsClampedAndHandlesZeroCash() {
    StreetPresentValue zero =
        new StreetPresentValue(math, StreetCompounding.MONTHLY, list("0"), list("1"));
    StreetPresentValue cheap =
        new StreetPresentValue(math, StreetCompounding.YEARLY, list("1"), list("0.1"));

    assertThat(zero.guess(BigDecimal.TEN)).isEqualByComparingTo("0.05");
    // (1 - 1000)/1000 / 0.1 = -9.99 clamps to -0.5, so the yield is -50%
    assertThat(cheap.guess(BigDecimal.valueOf(1000))).isEqualByComparingTo("-0.5");
  }

  @Test
  void guessIsClampedAtOneAboveAndBecomesTheCompoundingOfOne() {
    StreetPresentValue steep =
        new StreetPresentValue(math, StreetCompounding.HALF_YEARLY, list("1000"), list("0.1"));

    // (1000 - 1)/1/0.05 years = 19,980 clamps to 1, so the guess is m * (2^(1/m) - 1) for m = 2
    BigDecimal expected =
        BigDecimal.valueOf(2)
            .multiply(BigDecimal.TWO.sqrt(new java.math.MathContext(30)).subtract(BigDecimal.ONE));
    assertThat(steep.guess(BigDecimal.ONE).subtract(expected).abs())
        .isLessThan(new BigDecimal("1E-20"));
  }

  @Test
  void earlyValueIsFullOrPartialAboveTheCap() {
    StreetPresentValue pv =
        new StreetPresentValue(
            new DecimalMath(),
            StreetCompounding.HALF_YEARLY,
            list("5", "5", "105"),
            list("1", "2", "3"));
    BigDecimal rate = new BigDecimal("-0.5");
    BigDecimal full = pv.evaluate(rate).value();

    assertThat(pv.valueUntilAbove(rate, full)).isEqualByComparingTo(full);
    assertThat(pv.valueUntilAbove(rate, BigDecimal.ONE))
        .isGreaterThan(BigDecimal.ONE)
        .isLessThan(full);
  }

  @Test
  void negativeAmountDisablesTheEarlyStop() {
    StreetPresentValue pv =
        new StreetPresentValue(
            new DecimalMath(), StreetCompounding.YEARLY, list("10", "-5"), list("1", "2"));
    BigDecimal rate = new BigDecimal("0.1");

    assertThat(pv.valueUntilAbove(rate, BigDecimal.ONE))
        .isEqualByComparingTo(pv.evaluate(rate).value());
  }
}
