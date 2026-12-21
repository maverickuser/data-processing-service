package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import java.util.Optional;

/**
 * How many times a year a street yield compounds, stored as {@code street_yield_compounding} (LLD
 * section 24.5). A bond that pays interest at maturity, and a zero-coupon bond, compound yearly.
 */
public enum StreetCompounding {
  /** Twelve times a year, periods of one month. */
  MONTHLY(12),
  /** Four times a year, periods of three months. */
  QUARTERLY(4),
  /** Twice a year, periods of six months. */
  HALF_YEARLY(2),
  /** Once a year, periods of twelve months. */
  YEARLY(1);

  private static final int MONTHS_PER_YEAR = 12;

  private final int perYear;

  StreetCompounding(int perYear) {
    this.perYear = perYear;
  }

  /**
   * Returns the number of compounding periods in a year.
   *
   * @return 12, 4, 2 or 1
   */
  public int perYear() {
    return perYear;
  }

  /**
   * Returns the length of one period.
   *
   * @return 1, 3, 6 or 12 months
   */
  public int months() {
    return MONTHS_PER_YEAR / perYear;
  }

  /**
   * Maps an interest frequency to its compounding.
   *
   * @param frequency the interest frequency of LLD section 20.6
   * @return the compounding: yearly for {@code AT_MATURITY}, none for {@code OTHER}
   */
  public static Optional<StreetCompounding> of(InterestFrequency frequency) {
    return switch (frequency) {
      case MONTHLY -> Optional.of(MONTHLY);
      case QUARTERLY -> Optional.of(QUARTERLY);
      case HALF_YEARLY -> Optional.of(HALF_YEARLY);
      case YEARLY, AT_MATURITY -> Optional.of(YEARLY);
      case OTHER -> Optional.empty();
    };
  }
}
