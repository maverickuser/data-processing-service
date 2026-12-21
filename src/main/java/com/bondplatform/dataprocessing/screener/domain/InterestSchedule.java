package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A row's interest dates as loaded for the screener copy (LLD section 20.9, third load statement):
 * the distinct {@code due_date}s of its cash flows of either source category whose {@code
 * event_type}, trimmed and uppercased, is {@code INTEREST}. The load reads only what the interest
 * frequency rule of LLD section 20.6 needs.
 *
 * @param distinctDateCount the number of distinct interest dates in the whole schedule, capped at 2
 * @param datesFromAsOf up to 5 dates in ascending order: the latest one on or before the as-of
 *     date, if any, and the dates after it
 * @param lastDates the last up to 5 dates of the schedule, in ascending order
 */
public record InterestSchedule(
    int distinctDateCount, List<LocalDate> datesFromAsOf, List<LocalDate> lastDates) {

  /** The most dates either list holds. */
  public static final int MAX_DATES = 5;

  /** The cap on {@link #distinctDateCount()}. */
  public static final int MAX_COUNTED_DATES = 2;

  /** A schedule without interest dates. */
  public static final InterestSchedule NONE = new InterestSchedule(0, List.of(), List.of());

  /**
   * Keeps unmodifiable copies of the dates.
   *
   * @throws IllegalArgumentException if a list holds more than 5 dates or is not strictly
   *     ascending, if the count is not the size of {@code lastDates} capped at 2, or if exactly one
   *     list is empty
   */
  public InterestSchedule {
    datesFromAsOf = checkedDates(datesFromAsOf);
    lastDates = checkedDates(lastDates);
    if (distinctDateCount != Math.min(lastDates.size(), MAX_COUNTED_DATES)) {
      throw new IllegalArgumentException("The interest date count must match the last dates");
    }
    if (datesFromAsOf.isEmpty() != lastDates.isEmpty()) {
      throw new IllegalArgumentException("Both interest date lists must be empty or neither");
    }
  }

  /**
   * Builds the three lists of the copy's third load statement from a bond's full interest dates, so
   * that {@link #frequency} classifies them exactly as it does a row read from the copy (LLD
   * section 24.5).
   *
   * @param distinctInterestDates every distinct interest date of the bond, strictly ascending
   * @param asOfDate the date the dates from the as-of date are read for
   * @return the schedule: the count capped at 2, up to 5 dates from the latest one on or before
   *     {@code asOfDate} (from the first when none is), and the last 5; {@link #NONE} without dates
   * @throws IllegalArgumentException if the dates are not distinct and ascending
   */
  public static InterestSchedule of(List<LocalDate> distinctInterestDates, LocalDate asOfDate) {
    List<LocalDate> dates = checkedAscending(distinctInterestDates);
    if (dates.isEmpty()) {
      return NONE;
    }
    int start = 0;
    for (int index = 0; index < dates.size(); index++) {
      if (!dates.get(index).isAfter(asOfDate)) {
        start = index;
      }
    }
    List<LocalDate> fromAsOf = dates.subList(start, Math.min(dates.size(), start + MAX_DATES));
    List<LocalDate> last = dates.subList(Math.max(0, dates.size() - MAX_DATES), dates.size());
    return new InterestSchedule(Math.min(dates.size(), MAX_COUNTED_DATES), fromAsOf, last);
  }

  /**
   * Returns the interest frequency by the rule of LLD section 20.6.
   *
   * <p>It is {@link InterestFrequency#AT_MATURITY} when the schedule has exactly one date and it is
   * the redemption date. Otherwise the dates are {@code lastDates} for a row that is {@linkplain
   * Maturity#isMatured matured} at the as-of date or whose {@code datesFromAsOf} reach the end of
   * the schedule with their last date after the as-of date, and {@code datesFromAsOf} for any
   * other; with fewer than 2 of them it is {@link InterestFrequency#OTHER}. When the dates end on
   * the redemption date and the final gap is shorter than the window of the class holding strictly
   * more than half of the other gaps, that final gap is a short final period and the frequency is
   * that class. Otherwise it is the periodic frequency whose window holds strictly more than half
   * of all the gaps, or {@link InterestFrequency#OTHER} when none does.
   *
   * @param redemptionDate the row's redemption date, or {@code null} when not known
   * @param asOfDate the copy's as-of date, the date {@code datesFromAsOf} was loaded for
   * @return the frequency; never {@code null}
   */
  public InterestFrequency frequency(@Nullable LocalDate redemptionDate, LocalDate asOfDate) {
    if (distinctDateCount == 1 && lastDates.getFirst().equals(redemptionDate)) {
      return InterestFrequency.AT_MATURITY;
    }
    List<LocalDate> dates = classifiedDates(redemptionDate, asOfDate);
    if (dates.size() < 2) {
      return InterestFrequency.OTHER;
    }
    List<Long> gaps = new ArrayList<>();
    for (int index = 1; index < dates.size(); index++) {
      gaps.add(ChronoUnit.DAYS.between(dates.get(index - 1), dates.get(index)));
    }
    if (dates.getLast().equals(redemptionDate)) {
      InterestFrequency beforeFinalGap = majorityClass(gaps.subList(0, gaps.size() - 1));
      if (beforeFinalGap.windowStartsAfter(gaps.getLast())) {
        return beforeFinalGap;
      }
    }
    return majorityClass(gaps);
  }

  /**
   * The dates the frequency is read from: the last dates for a matured row, and for a row whose
   * dates from the as-of date reach the end of the schedule with an interest date still after the
   * as-of date, which the last dates then contain; otherwise the dates from the as-of date.
   */
  private List<LocalDate> classifiedDates(@Nullable LocalDate redemptionDate, LocalDate asOfDate) {
    if (Maturity.isMatured(redemptionDate, asOfDate) || datesFromAsOf.isEmpty()) {
      return lastDates;
    }
    LocalDate lastFromAsOf = datesFromAsOf.getLast();
    boolean endsAfterAsOf =
        lastFromAsOf.equals(lastDates.getLast()) && lastFromAsOf.isAfter(asOfDate);
    return endsAfterAsOf ? lastDates : datesFromAsOf;
  }

  /**
   * Returns the periodic class holding strictly more than half of the gaps, unclassified gaps
   * counted, or {@link InterestFrequency#OTHER} when none does or there are no gaps.
   */
  private static InterestFrequency majorityClass(List<Long> gaps) {
    Map<InterestFrequency, Integer> gapsByClass = new EnumMap<>(InterestFrequency.class);
    for (long gapDays : gaps) {
      InterestFrequency.forGap(gapDays)
          .ifPresent(frequency -> gapsByClass.merge(frequency, 1, Integer::sum));
    }
    return gapsByClass.entrySet().stream()
        .filter(entry -> 2 * entry.getValue() > gaps.size())
        .map(Map.Entry::getKey)
        .findFirst()
        .orElse(InterestFrequency.OTHER);
  }

  private static List<LocalDate> checkedAscending(List<LocalDate> dates) {
    List<LocalDate> copy = List.copyOf(dates);
    for (int index = 1; index < copy.size(); index++) {
      if (!copy.get(index - 1).isBefore(copy.get(index))) {
        throw new IllegalArgumentException("Interest dates must be distinct and ascending");
      }
    }
    return copy;
  }

  private static List<LocalDate> checkedDates(List<LocalDate> dates) {
    List<LocalDate> copy = List.copyOf(dates);
    if (copy.size() > MAX_DATES) {
      throw new IllegalArgumentException("At most 5 interest dates may be loaded per list");
    }
    for (int index = 1; index < copy.size(); index++) {
      if (!copy.get(index - 1).isBefore(copy.get(index))) {
        throw new IllegalArgumentException("Interest dates must be distinct and ascending");
      }
    }
    return copy;
  }
}
