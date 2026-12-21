package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.bondyield.domain.PresentValue.Evaluation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The XIRR present value and its slope (LLD sections 24.5 and 24.6), against closed forms. */
class XirrPresentValueTest {
  private final DecimalMath math = new DecimalMath();

  @Test
  void discountsEachCashFlowByItsOwnDays() {
    XirrPresentValue pv =
        new XirrPresentValue(
            math, List.of(BigDecimal.valueOf(10), BigDecimal.valueOf(110)), List.of(365, 730));
    Evaluation at = pv.evaluate(new BigDecimal("0.1"));
    // 10 / 1.1 + 110 / 1.21 = 100
    assertThat(at.value().subtract(BigDecimal.valueOf(100)).abs())
        .isLessThan(new BigDecimal("1E-15"));
  }

  @Test
  void theSlopeIsTheDerivative() {
    XirrPresentValue pv =
        new XirrPresentValue(
            math, List.of(BigDecimal.valueOf(10), BigDecimal.valueOf(110)), List.of(365, 730));
    // d/dr [10 (1+r)^-1 + 110 (1+r)^-2] = -10 / 1.21 - 220 / 1.331
    BigDecimal expected =
        BigDecimal.valueOf(-10)
            .divide(new BigDecimal("1.21"), 30, java.math.RoundingMode.HALF_EVEN)
            .subtract(
                BigDecimal.valueOf(220)
                    .divide(new BigDecimal("1.331"), 30, java.math.RoundingMode.HALF_EVEN));
    assertThat(pv.evaluate(new BigDecimal("0.1")).slope().subtract(expected).abs())
        .isLessThan(new BigDecimal("1E-15"));
  }

  @Test
  void rateOfMinusOneOrLessCannotBeEvaluated() {
    XirrPresentValue pv = new XirrPresentValue(math, List.of(BigDecimal.TEN), List.of(30));
    assertThatThrownBy(() -> pv.evaluate(BigDecimal.ONE.negate()))
        .isInstanceOf(ArithmeticException.class);
  }

  @Test
  void refusesInconsistentInputs() {
    List<BigDecimal> one = List.of(BigDecimal.TEN);
    assertThatThrownBy(() -> new XirrPresentValue(math, List.of(), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new XirrPresentValue(math, one, List.of(1, 2)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new XirrPresentValue(math, one, List.of(0)))
        .isInstanceOf(IllegalArgumentException.class);
    List<BigDecimal> two = List.of(BigDecimal.TEN, BigDecimal.TEN);
    assertThatThrownBy(() -> new XirrPresentValue(math, two, List.of(5, 5)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new XirrPresentValue(math, two, List.of(9, 5)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // The solver's bracket checks may stop early; they must decide as the full value does
  @Test
  void earlyValueIsFullOrPartialAboveTheCap() {
    List<BigDecimal> amounts = List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.valueOf(110));
    XirrPresentValue pv = new XirrPresentValue(math, amounts, List.of(100, 200, 300));
    BigDecimal rate = new BigDecimal("-0.5");
    BigDecimal full = pv.evaluate(rate).value();

    assertThat(pv.valueUntilAbove(rate, full)).isEqualByComparingTo(full);
    assertThat(pv.valueUntilAbove(rate, full.add(BigDecimal.ONE))).isEqualByComparingTo(full);
    BigDecimal partial = pv.valueUntilAbove(rate, BigDecimal.ONE);
    assertThat(partial).isGreaterThan(BigDecimal.ONE).isLessThan(full);
  }

  @Test
  void negativeAmountDisablesTheEarlyStop() {
    List<BigDecimal> amounts = List.of(BigDecimal.TEN, BigDecimal.valueOf(-5));
    XirrPresentValue pv = new XirrPresentValue(math, amounts, List.of(100, 200));
    BigDecimal rate = new BigDecimal("0.1");

    assertThat(pv.valueUntilAbove(rate, BigDecimal.ONE))
        .isEqualByComparingTo(pv.evaluate(rate).value());
  }
}
