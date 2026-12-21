package com.bondplatform.dataprocessing.screener.domain;

/**
 * How often a bond's street yield compounds (LLD section 24.5), as stored in {@code
 * security_yields.street_yield_compounding}. It is not the payout frequency of the bond. It lives
 * in the screener's domain because {@code screener} may not depend on {@code bondyield}.
 */
public enum YieldCompounding {
  /** Twelve times a year. */
  MONTHLY,
  /** Four times a year. */
  QUARTERLY,
  /** Twice a year. */
  HALF_YEARLY,
  /** Once a year, also for zero-coupon bonds and bonds paid at maturity. */
  YEARLY
}
