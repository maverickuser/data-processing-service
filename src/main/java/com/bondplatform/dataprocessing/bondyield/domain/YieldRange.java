package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;

/**
 * The range rule of LLD section 24.6: a converged yield from -5% to 50%, bounds included, is shown;
 * any other is {@code OUT_OF_RANGE} and stored without being sent.
 */
public final class YieldRange {
  private static final BigDecimal LOWEST = new BigDecimal("-0.05");
  private static final BigDecimal HIGHEST = new BigDecimal("0.50");

  private YieldRange() {}

  /**
   * Returns whether a converged yield is shown.
   *
   * @param yield a decimal yield (0.05 is 5%)
   * @return true when it lies from -0.05 to 0.50 inclusive
   */
  public static boolean isShown(BigDecimal yield) {
    return yield.compareTo(LOWEST) >= 0 && yield.compareTo(HIGHEST) <= 0;
  }
}
