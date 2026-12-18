package com.bondplatform.dataprocessing.screener.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Optional;

/** The length of one bar of a volume series (LLD section 20.13, decision 0015). */
public enum VolumeBucket {
  /** One bar per market day. */
  DAY,
  /** One bar per week, Monday to Sunday. */
  WEEK,
  /** One bar per calendar month. */
  MONTH;

  /**
   * Returns the bucket a wire name names.
   *
   * @param wireName the parameter value, such as {@code WEEK}
   * @return the bucket, or empty when the name is not one
   */
  public static Optional<VolumeBucket> forWireName(String wireName) {
    return Arrays.stream(values()).filter(bucket -> bucket.name().equals(wireName)).findFirst();
  }

  /**
   * Returns the first calendar day of the bucket holding a day.
   *
   * @param day a market day
   * @return that day, its week's Monday, or its month's first day
   */
  public LocalDate start(LocalDate day) {
    return switch (this) {
      case DAY -> day;
      case WEEK -> day.with(DayOfWeek.MONDAY);
      case MONTH -> day.withDayOfMonth(1);
    };
  }
}
