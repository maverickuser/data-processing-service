package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The matured rule and the years-to-maturity bounds of LLD section 20.6, kept in one place for
 * every rule that depends on them.
 */
public final class Maturity {

  private static final BigDecimal MONTHS_PER_YEAR = BigDecimal.valueOf(12);

  private Maturity() {}

  /**
   * Returns the date a maturity bound of some years falls on: the as-of date plus {@code 12·years}
   * calendar months. Years are never counted as a fraction of days.
   *
   * @param asOfDate the copy's as-of date
   * @param years the bound in years, a multiple of 0.25 and not negative
   * @return the as-of date plus that whole number of months
   * @throws IllegalArgumentException if the years are negative or not a whole number of months
   */
  public static LocalDate bound(LocalDate asOfDate, BigDecimal years) {
    BigDecimal months = years.multiply(MONTHS_PER_YEAR);
    if (months.signum() < 0 || months.stripTrailingZeros().scale() > 0) {
      throw new IllegalArgumentException("A maturity bound must be a whole number of months");
    }
    return asOfDate.plusMonths(months.longValueExact());
  }

  /**
   * Returns whether a row is matured: its redemption date is before the as-of date. A row without a
   * redemption date is never matured.
   *
   * @param redemptionDate the row's redemption date, or {@code null} when not known
   * @param asOfDate the copy's as-of date
   * @return whether the row is matured
   */
  public static boolean isMatured(@Nullable LocalDate redemptionDate, LocalDate asOfDate) {
    return redemptionDate != null && redemptionDate.isBefore(asOfDate);
  }
}
