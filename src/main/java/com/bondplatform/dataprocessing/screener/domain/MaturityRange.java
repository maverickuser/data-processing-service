package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The {@code maturityMinYears} and {@code maturityMaxYears} filter of LLD section 20.7. The whole
 * range 0–10 does not restrict; a maximum of 10 has no upper bound. A bound of {@code y} years is
 * the as-of date plus {@code 12·y} calendar months (LLD section 20.6).
 *
 * @param minYears the earliest maturity matched, in years from the as-of date, inclusive
 * @param maxYears the latest maturity matched, inclusive, or no upper bound when it is 10
 */
public record MaturityRange(BigDecimal minYears, BigDecimal maxYears) {

  /** The largest maximum, which has no upper bound. */
  public static final BigDecimal OPEN_TOP = new BigDecimal("10");

  /** The default range, 0–10, which does not restrict. */
  public static final MaturityRange WHOLE = new MaturityRange(BigDecimal.ZERO, OPEN_TOP);

  private static final BigDecimal MONTHS_PER_YEAR = new BigDecimal("12");

  /**
   * Checks the range.
   *
   * @throws IllegalArgumentException if an end is off the 0.25 grid or outside 0–10, or {@code
   *     minYears > maxYears}
   */
  public MaturityRange {
    QuarterGrid.requireRange(minYears, maxYears, OPEN_TOP, "Maturity range");
  }

  /** Returns whether the range restricts rows: it is anything but the whole 0–10. */
  public boolean isActive() {
    return minYears.signum() != 0 || maxYears.compareTo(OPEN_TOP) != 0;
  }

  /**
   * Returns the earliest redemption date an active range matches: the as-of date plus {@code
   * 12·minYears} months. It is never before the as-of date, so matured rows never match.
   *
   * @param asOfDate the copy's as-of date
   * @return the inclusive lower bound
   */
  public LocalDate earliest(LocalDate asOfDate) {
    return plusYears(asOfDate, minYears);
  }

  /**
   * Returns the latest redemption date an active range matches, or {@code null} when the maximum is
   * 10, which has no upper bound.
   *
   * @param asOfDate the copy's as-of date
   * @return the inclusive upper bound, or {@code null} for none
   */
  public @Nullable LocalDate latest(LocalDate asOfDate) {
    return maxYears.compareTo(OPEN_TOP) == 0 ? null : plusYears(asOfDate, maxYears);
  }

  private static LocalDate plusYears(LocalDate asOfDate, BigDecimal years) {
    // A multiple of 0.25 years is a whole number of months.
    return asOfDate.plusMonths(years.multiply(MONTHS_PER_YEAR).longValueExact());
  }
}
