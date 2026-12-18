package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * The {@code priceMin} and {@code priceMax} filter of LLD section 20.7 (decision 0013): the price
 * of one bond in rupees, the latest BSE close as stored. Either end may be absent; a range with no
 * end does not restrict.
 *
 * @param min the lowest close price matched, inclusive, or {@code null} for no lower bound
 * @param max the highest close price matched, inclusive, or {@code null} for no upper bound
 */
public record PriceRange(@Nullable BigDecimal min, @Nullable BigDecimal max) {

  /** The default range, with no end, which does not restrict. */
  public static final PriceRange WHOLE = new PriceRange(null, null);

  /**
   * Checks the range.
   *
   * @throws IllegalArgumentException if an end is negative or {@code min > max}
   */
  public PriceRange {
    if ((min != null && min.signum() < 0) || (max != null && max.signum() < 0)) {
      throw new IllegalArgumentException("Price range ends must not be negative");
    }
    if (min != null && max != null && min.compareTo(max) > 0) {
      throw new IllegalArgumentException("Price range minimum must not exceed its maximum");
    }
  }

  /** Returns whether the range restricts rows: it has at least one end. */
  public boolean isActive() {
    return min != null || max != null;
  }

  /**
   * Returns whether a close price is in the range. An inactive range matches every row, a missing
   * price included; an active one requires a known price.
   *
   * @param closePrice the row's latest close price, or {@code null} when not stored
   * @return whether the row passes this filter
   */
  public boolean matches(@Nullable BigDecimal closePrice) {
    if (!isActive()) {
      return true;
    }
    return closePrice != null
        && (min == null || closePrice.compareTo(min) >= 0)
        && (max == null || closePrice.compareTo(max) <= 0);
  }
}
