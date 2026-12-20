package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/**
 * The time from the as-of date to redemption, in the unit a reader is told it in (decision 0017).
 *
 * @param value whole days or whole calendar months, or years to one decimal place
 * @param unit what {@code value} counts
 */
public record TimeToMaturity(BigDecimal value, Unit unit) {

  private static final long DAYS_BELOW = 60;
  private static final long MONTHS_PER_YEAR = 12;

  /** What a {@link TimeToMaturity} value counts. */
  public enum Unit {
    DAYS,
    MONTHS,
    YEARS
  }

  /**
   * Returns the time left: days when fewer than 60 (0 on the redemption date), whole calendar
   * months when fewer than 12, else years, the whole months divided by 12 and rounded half up to
   * one decimal place.
   *
   * @param redemptionDate the row's redemption date, or {@code null} when not known
   * @param asOfDate the copy's as-of date
   * @return the time left, or {@code null} without a redemption date or for a matured row
   */
  public static @Nullable TimeToMaturity of(
      @Nullable LocalDate redemptionDate, LocalDate asOfDate) {
    if (redemptionDate == null || Maturity.isMatured(redemptionDate, asOfDate)) {
      return null;
    }
    long days = ChronoUnit.DAYS.between(asOfDate, redemptionDate);
    if (days < DAYS_BELOW) {
      return new TimeToMaturity(BigDecimal.valueOf(days), Unit.DAYS);
    }
    long months = ChronoUnit.MONTHS.between(asOfDate, redemptionDate);
    if (months < MONTHS_PER_YEAR) {
      return new TimeToMaturity(BigDecimal.valueOf(months), Unit.MONTHS);
    }
    BigDecimal years =
        BigDecimal.valueOf(months)
            .divide(BigDecimal.valueOf(MONTHS_PER_YEAR), 1, RoundingMode.HALF_UP);
    return new TimeToMaturity(years, Unit.YEARS);
  }
}
