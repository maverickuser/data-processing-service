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
}
