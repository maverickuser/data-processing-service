package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The bars of a volume series and its usual range (LLD section 20.13, decision 0015). Units are
 * exact; only the bar heights, which are for drawing, are whole percentages rounded down.
 *
 * @param bars one bar per bucket holding a market day, oldest first
 * @param totalUnits the units over every bar
 * @param band the 25th to 75th percentile of the bars' units, or {@code null} without bars
 */
public record VolumeSeries(List<Bar> bars, BigInteger totalUnits, @Nullable Band band) {

  private static final BigInteger HUNDRED = BigInteger.valueOf(100);
  private static final int LOW_PERCENTILE = 25;
  private static final int HIGH_PERCENTILE = 75;

  /** Keeps an unmodifiable copy of the bars. */
  public VolumeSeries {
    bars = List.copyOf(bars);
  }

  /**
   * One bar.
   *
   * @param firstDay the bar's first market day
   * @param lastDay the bar's last market day
   * @param units the units traded over its market days
   * @param heightPercent its units as a whole percentage of the tallest bar's, rounded down; 0 when
   *     no bar has units
   */
  public record Bar(LocalDate firstDay, LocalDate lastDay, BigInteger units, int heightPercent) {}

  /**
   * The usual range of the bars: nearest-rank percentiles, so each end is one bar's units.
   *
   * @param low the 25th percentile
   * @param high the 75th percentile
   * @param lowPercent {@code low} as a bar height
   * @param highPercent {@code high} as a bar height
   */
  public record Band(BigInteger low, BigInteger high, int lowPercent, int highPercent) {}

  /**
   * Builds the series of a window.
   *
   * @param volumes the window's market days and units
   * @param bucket the bar length
   * @return one bar per bucket holding a market day, with heights and band
   */
  public static VolumeSeries of(DailyVolumes volumes, VolumeBucket bucket) {
    Map<LocalDate, List<LocalDate>> daysByBucket = new LinkedHashMap<>();
    for (LocalDate day : volumes.marketDays()) {
      daysByBucket.computeIfAbsent(bucket.start(day), start -> new ArrayList<>()).add(day);
    }
    List<BigInteger> units = new ArrayList<>();
    for (List<LocalDate> days : daysByBucket.values()) {
      units.add(
          days.stream()
              .map(day -> volumes.unitsByDay().getOrDefault(day, BigInteger.ZERO))
              .reduce(BigInteger.ZERO, BigInteger::add));
    }
    BigInteger tallest = units.stream().max(BigInteger::compareTo).orElse(BigInteger.ZERO);
    List<Bar> bars = new ArrayList<>();
    int index = 0;
    for (List<LocalDate> days : daysByBucket.values()) {
      BigInteger barUnits = units.get(index++);
      bars.add(new Bar(days.getFirst(), days.getLast(), barUnits, height(barUnits, tallest)));
    }
    BigInteger total = units.stream().reduce(BigInteger.ZERO, BigInteger::add);
    return new VolumeSeries(bars, total, band(units, tallest));
  }

  private static @Nullable Band band(List<BigInteger> units, BigInteger tallest) {
    if (units.isEmpty()) {
      return null;
    }
    List<BigInteger> sorted = units.stream().sorted().toList();
    BigInteger low = nearestRank(sorted, LOW_PERCENTILE);
    BigInteger high = nearestRank(sorted, HIGH_PERCENTILE);
    return new Band(low, high, height(low, tallest), height(high, tallest));
  }

  /** The value at rank ceil(p × n / 100), counted from 1, of an ascending list. */
  private static BigInteger nearestRank(List<BigInteger> sorted, int percentile) {
    int rank = Math.ceilDiv(percentile * sorted.size(), 100);
    return sorted.get(Math.max(rank, 1) - 1);
  }

  private static int height(BigInteger units, BigInteger tallest) {
    return tallest.signum() == 0 ? 0 : units.multiply(HUNDRED).divide(tallest).intValueExact();
  }
}
