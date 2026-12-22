package com.bondplatform.dataprocessing.screener.domain;

/**
 * How a bond's close price is quoted (LLD section 26.4, decision 0028). It lives in the screener's
 * domain because the read API and the {@code bondyield} package both use it, and the screener may
 * not depend on {@code bondyield}.
 */
public enum PriceBasis {
  /** The close excludes accrued interest. */
  CLEAN,
  /** The close includes accrued interest. */
  DIRTY,
  /** A cumulative bond: the close holds the interest built up since issue. */
  ACCRETED
}
