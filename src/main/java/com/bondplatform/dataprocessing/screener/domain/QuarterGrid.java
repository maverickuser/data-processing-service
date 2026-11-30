package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;

/** The bounds check shared by the coupon and maturity ranges of LLD section 20.7. */
final class QuarterGrid {

  private static final BigDecimal STEP = new BigDecimal("0.25");

  private QuarterGrid() {}

  /**
   * Rejects a range whose ends are off the 0.25 grid, outside {@code [0, top]}, or reversed.
   *
   * @param min the lower end
   * @param max the upper end
   * @param top the largest allowed value
   * @param rangeName the range's name, used in the message
   * @throws IllegalArgumentException if either end or their order is not allowed
   */
  static void requireRange(BigDecimal min, BigDecimal max, BigDecimal top, String rangeName) {
    if (!isAllowed(min, top) || !isAllowed(max, top)) {
      throw new IllegalArgumentException(
          rangeName + " ends must be multiples of 0.25 from 0 to " + top.toPlainString());
    }
    if (min.compareTo(max) > 0) {
      throw new IllegalArgumentException(rangeName + " minimum must not exceed its maximum");
    }
  }

  private static boolean isAllowed(BigDecimal value, BigDecimal top) {
    return value.signum() >= 0 && value.compareTo(top) <= 0 && value.remainder(STEP).signum() == 0;
  }
}
