package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/**
 * The age of a date on the screener's as-of date, and whether that makes it stale (LLD section
 * 20.6, decision 0016). The site shows both as sent, so it does no date arithmetic.
 *
 * @param days whole calendar days from the date to the as-of date; never negative
 * @param stale whether {@code days} is more than {@link #STALE_AFTER_DAYS}
 */
public record DataAge(long days, boolean stale) {

  /** The most days a date may be old and still not be stale. */
  public static final long STALE_AFTER_DAYS = 7;

  /**
   * Checks the age.
   *
   * @throws IllegalArgumentException when {@code days} is negative or {@code stale} disagrees with
   *     it
   */
  public DataAge {
    if (days < 0) {
      throw new IllegalArgumentException("A data age is never negative");
    }
    if (stale != days > STALE_AFTER_DAYS) {
      throw new IllegalArgumentException("A data age is stale exactly when it is over 7 days");
    }
  }

  /**
   * Returns the age of a date on an as-of date: the whole calendar days from one to the other, or 0
   * when the date is after the as-of date. Both dates are the {@code Asia/Kolkata} dates as stored.
   *
   * @param date the date whose age is wanted, or {@code null} when it is not known
   * @param asOfDate the as-of date of the screener copy
   * @return the age, or {@code null} for a {@code null} date; never throws for a known date
   */
  public static @Nullable DataAge of(@Nullable LocalDate date, LocalDate asOfDate) {
    if (date == null) {
      return null;
    }
    long days = Math.max(0, ChronoUnit.DAYS.between(date, asOfDate));
    return new DataAge(days, days > STALE_AFTER_DAYS);
  }
}
