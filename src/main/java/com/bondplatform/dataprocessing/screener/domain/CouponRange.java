package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * The {@code couponMin} and {@code couponMax} filter of LLD section 20.7, in percentage points. The
 * whole range 0–16 does not restrict; a maximum of 16 has no upper bound.
 *
 * @param min the lowest coupon matched, inclusive
 * @param max the highest coupon matched, inclusive, or no upper bound when it is 16
 */
public record CouponRange(BigDecimal min, BigDecimal max) {

  /** The largest maximum, which has no upper bound. */
  public static final BigDecimal OPEN_TOP = new BigDecimal("16");

  /** The default range, 0–16, which does not restrict. */
  public static final CouponRange WHOLE = new CouponRange(BigDecimal.ZERO, OPEN_TOP);

  /**
   * Checks the range.
   *
   * @throws IllegalArgumentException if an end is off the 0.25 grid or outside 0–16, or {@code min
   *     > max}
   */
  public CouponRange {
    QuarterGrid.requireRange(min, max, OPEN_TOP, "Coupon range");
  }

  /** Returns whether the range restricts rows: it is anything but the whole 0–16. */
  public boolean isActive() {
    return min.signum() != 0 || max.compareTo(OPEN_TOP) != 0;
  }

  /**
   * Returns whether a coupon is in the range. An inactive range matches every row, a missing coupon
   * included; an active one requires a known coupon.
   *
   * @param couponRate the row's coupon in percentage points, or {@code null} when not known
   * @return whether the row passes this filter
   */
  public boolean matches(@Nullable BigDecimal couponRate) {
    if (!isActive()) {
      return true;
    }
    if (couponRate == null || couponRate.compareTo(min) < 0) {
      return false;
    }
    return max.compareTo(OPEN_TOP) == 0 || couponRate.compareTo(max) <= 0;
  }
}
