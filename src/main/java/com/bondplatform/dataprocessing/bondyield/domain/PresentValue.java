package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;

/**
 * A bond's present value as a function of the yield, for {@link YieldSolver}. The value must fall
 * strictly as the yield rises, which holds when every cash flow is 0 or more (LLD section 24.6).
 */
public interface PresentValue {
  /**
   * The present value of the cash flows and its slope at one yield.
   *
   * @param value the sum of the discounted cash flows
   * @param slope the derivative of that sum with respect to the yield (negative)
   */
  record Evaluation(BigDecimal value, BigDecimal slope) {}

  /**
   * Evaluates the present value and its derivative in one pass.
   *
   * @param rate the yield as a decimal (0.05 is 5%), above -1
   * @return the sum of the discounted cash flows and its slope
   * @throws ArithmeticException when the arithmetic cannot be carried out
   */
  Evaluation evaluate(BigDecimal rate);

  /**
   * The present value at one yield, or a partial sum proving it exceeds {@code cap}. The solver
   * uses it for its bracket checks, which need neither the slope nor the sum of cash flows once
   * they already pass the price. The default evaluates in full.
   *
   * @param rate the yield as a decimal, above -1
   * @param cap the price the caller compares the value with
   * @return the exact value, or a value above {@code cap} that the exact value is at least as large
   *     as
   * @throws ArithmeticException when the arithmetic cannot be carried out
   */
  default BigDecimal valueUntilAbove(BigDecimal rate, BigDecimal cap) {
    return evaluate(rate).value();
  }
}
