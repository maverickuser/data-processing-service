package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * A row's repayment structure (LLD section 20.6). The constant names are the wire names of the
 * {@code structure} filter and response field, declared in the order of that allow-list (LLD
 * section 20.7).
 */
public enum Structure {
  /** A coupon rate is known, is not {@code 0}, and no partial redemption is recorded. */
  REGULAR,
  /** The coupon rate is {@code 0}. */
  ZERO_COUPON,
  /** A cash flow is a partial redemption, and the coupon rate is not {@code 0}. */
  PART_REPAYMENT,
  /** No coupon rate and no partial redemption. */
  NOT_KNOWN;

  /**
   * Returns the structure by the first rule that applies: {@link #ZERO_COUPON} when the coupon rate
   * is numerically {@code 0}, then {@link #PART_REPAYMENT} when a partial redemption is recorded,
   * then {@link #NOT_KNOWN} without a coupon rate, otherwise {@link #REGULAR}.
   *
   * @param couponRate the coupon rate in percentage points, or {@code null} when not known
   * @param hasPartialRedemption whether the security has a cash flow whose {@code event_type},
   *     trimmed and uppercased, is {@code PARTIAL REDEMPTION}
   * @return the structure
   */
  public static Structure of(@Nullable BigDecimal couponRate, boolean hasPartialRedemption) {
    if (couponRate != null && couponRate.signum() == 0) {
      return ZERO_COUPON;
    }
    if (hasPartialRedemption) {
      return PART_REPAYMENT;
    }
    return couponRate == null ? NOT_KNOWN : REGULAR;
  }
}
