package com.bondplatform.dataprocessing.screener.domain;

/**
 * Why a bond's yield figure has no shown value (LLD section 24.1). It lives in the screener's
 * domain because the screener's responses and the {@code bondyield} package both use it, and the
 * screener may not depend on {@code bondyield}. A data condition is always a reason, never a yield
 * of 0.
 */
public enum YieldReason {
  /** The summary has no usable close price (or, for the VWAP yield, no volume or turnover). */
  NO_PRICE,
  /** The bond's redemption date is on or before settlement, or no payment is left to receive. */
  MATURED,
  /** NSDL lists no schedule cash flows for the bond. */
  NO_CASH_FLOWS,
  /** A payment still to come has no amount. */
  MISSING_FUTURE_AMOUNTS,
  /** The schedule contradicts itself or the bond's facts, so no honest yield exists. */
  INCONSISTENT_SCHEDULE,
  /** The interest dates fit no regular frequency, so no street yield is attempted. */
  IRREGULAR_SCHEDULE,
  /** The solver did not converge, or the price is zero or negative. */
  NOT_CONVERGED,
  /** The root lies outside the shown range; the value, when there is one, is stored, not sent. */
  OUT_OF_RANGE,
  /**
   * The price settles fewer than 91 days before the final redemption (decision 0032); the value,
   * when there is one, is stored, not sent.
   */
  TOO_CLOSE_TO_MATURITY,
  /** NSDL's payments contradict the bond's terms and cannot be repaired (decision 0038). */
  SCHEDULE_DIFFERS_FROM_TERMS,
  /**
   * Nothing says whether the price holds the accrued interest, and the two readings give yields far
   * apart on opposite sides of the coupon (decision 0041); the value is stored, not sent.
   */
  PRICE_BASIS_UNKNOWN,
  /** The calculation itself failed (a defect, contained per bond). */
  CALCULATION_ERROR,
  /** No record has been computed yet for the summary. */
  NOT_YET_COMPUTED
}
