package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How often some bonds traded over a volume window, counted from their first traded day (LLD
 * section 20.13, decision 0016, AC-6 as amended at G2). A market day is traded when the bonds'
 * units on it are above 0. Counts are whole market days; nothing is rounded.
 *
 * @param firstTradedDay the window's first traded market day, or {@code null} when none traded
 * @param marketDays the window's market days from {@code firstTradedDay} on; every market day of
 *     the window when none traded
 * @param daysTraded the traded market days
 * @param longestNoTradeDays the most consecutive market days without a trade from {@code
 *     firstTradedDay} on, a run still open on the window's last market day included; every market
 *     day of the window when none traded
 * @param lastTradedDay the window's last traded market day, or {@code null} when none traded
 */
public record LiquidityStatistics(
    @Nullable LocalDate firstTradedDay,
    int marketDays,
    int daysTraded,
    int longestNoTradeDays,
    @Nullable LocalDate lastTradedDay) {

  /**
   * Checks the counts.
   *
   * @throws IllegalArgumentException when a count is negative, or exactly one of the traded days is
   *     {@code null}
   */
  public LiquidityStatistics {
    if (marketDays < 0 || daysTraded < 0 || longestNoTradeDays < 0) {
      throw new IllegalArgumentException("Liquidity counts are never negative");
    }
    if ((firstTradedDay == null) != (lastTradedDay == null)) {
      throw new IllegalArgumentException(
          "A window has both a first and a last traded day, or none");
    }
  }

  /**
   * Works out the statistics of a window from the same market days and units as its bars.
   *
   * @param volumes the window's market days, ascending, and the units traded on each; a day absent
   *     from the units is not traded
   * @return the statistics; zeros and {@code null} days for a window without market days
   */
  public static LiquidityStatistics of(DailyVolumes volumes) {
    List<LocalDate> days = volumes.marketDays();
    int first = firstTradedIndex(volumes);
    if (first < 0) {
      return new LiquidityStatistics(null, days.size(), 0, days.size(), null);
    }
    LocalDate lastTraded = days.get(first);
    int traded = 0;
    int gap = 0;
    int longestGap = 0;
    for (LocalDate day : days.subList(first, days.size())) {
      if (isTraded(volumes, day)) {
        lastTraded = day;
        traded++;
        gap = 0;
      } else {
        gap++;
        longestGap = Math.max(longestGap, gap);
      }
    }
    return new LiquidityStatistics(
        days.get(first), days.size() - first, traded, longestGap, lastTraded);
  }

  /** The index of the first traded market day, or -1 when none traded. */
  private static int firstTradedIndex(DailyVolumes volumes) {
    List<LocalDate> days = volumes.marketDays();
    for (int index = 0; index < days.size(); index++) {
      if (isTraded(volumes, days.get(index))) {
        return index;
      }
    }
    return -1;
  }

  private static boolean isTraded(DailyVolumes volumes, LocalDate day) {
    return volumes.unitsByDay().getOrDefault(day, BigInteger.ZERO).signum() > 0;
  }
}
