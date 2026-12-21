package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-SCR-14: the interest frequency rule (LLD section 20.6) over the loaded interest
 * dates, table-driven over every rule: at maturity, too few dates, each gap class, the majority
 * rule, business-day shifts, window edges, the matured window, the look-back to the last dates once
 * the dates from the as-of date reach the end of the schedule, and the short final period.
 */
class InterestScheduleTest {

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      nullValues = "-",
      textBlock =
          """
          # case | count | dates from as-of | last dates | redemption | as-of | frequency
          monthly | 2 | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-05-15 \
            | 2026-08-15 2026-09-15 2026-10-15 2026-11-15 2026-12-15 | 2026-12-15 | 2026-11-28 | MONTHLY
          quarterly | 2 | 2026-01-15 2026-04-15 2026-07-15 2026-10-15 2027-01-15 \
            | 2027-01-15 2027-04-15 2027-07-15 2027-10-15 2028-01-15 | 2028-01-15 | 2026-11-28 | QUARTERLY
          half-yearly | 2 | 2026-01-15 2026-07-15 2027-01-15 2027-07-15 2028-01-15 \
            | 2027-01-15 2027-07-15 2028-01-15 2028-07-15 2029-01-15 | 2029-01-15 | 2026-11-28 \
            | HALF_YEARLY
          yearly across a leap day | 2 | 2026-06-08 2027-06-08 2028-06-08 2029-06-08 \
            | 2025-06-09 2026-06-08 2027-06-08 2028-06-08 2029-06-08 | 2029-06-08 | 2026-11-28 | YEARLY
          business-day shift: due dates moved to Monday stay yearly \
            | 2 | 2025-06-09 2026-06-08 2027-06-08 2028-06-08 2029-06-08 \
            | 2025-06-09 2026-06-08 2027-06-08 2028-06-08 2029-06-08 | 2029-06-08 | 2026-11-28 | YEARLY
          business-day shift: monthly 15th moved to the 17th \
            | 2 | 2026-01-15 2026-02-17 2026-03-16 2026-04-15 2026-05-15 \
            | 2026-01-15 2026-02-17 2026-03-16 2026-04-15 2026-05-15 | - | 2026-11-28 | MONTHLY
          at maturity: one date equal to redemption | 1 | 2027-03-31 | 2027-03-31 | 2027-03-31 \
            | 2026-11-28 | AT_MATURITY
          at maturity holds for a matured row | 1 | 2025-03-31 | 2025-03-31 | 2025-03-31 | 2026-11-28 \
            | AT_MATURITY
          one date elsewhere than redemption | 1 | 2026-12-31 | 2026-12-31 | 2027-03-31 | 2026-11-28 \
            | OTHER
          one date without a redemption date | 1 | 2026-12-31 | 2026-12-31 | - | 2026-11-28 | OTHER
          no interest dates | 0 | | | 2027-03-31 | 2026-11-28 | OTHER
          one date from as-of reaches the end of the schedule, so the last dates \
            | 2 | 2026-12-15 | 2026-08-15 2026-09-15 2026-10-15 2026-11-15 2026-12-15 | 2027-01-15 \
            | 2026-11-28 | MONTHLY
          two dates from as-of reach the end of the schedule, so the last dates \
            | 2 | 2026-11-15 2026-12-15 \
            | 2026-08-15 2026-09-15 2026-10-15 2026-11-15 2026-12-15 | 2026-12-15 | 2026-11-28 | MONTHLY
          two dates in the whole schedule give one gap | 2 | 2026-11-15 2026-12-15 \
            | 2026-11-15 2026-12-15 | 2026-12-15 | 2026-11-28 | MONTHLY
          not at the end of the schedule, so the dates from as-of, not the last dates \
            | 2 | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-05-15 \
            | 2027-01-15 2027-04-15 2027-07-15 2027-10-15 2028-01-15 | 2028-01-15 | 2026-01-20 | MONTHLY
          majority: 3 of 4 gaps monthly | 2 | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-07-15 \
            | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-07-15 | - | 2026-11-28 | MONTHLY
          majority: 2 of 3 gaps quarterly | 2 | 2026-01-15 2026-04-15 2026-07-15 2026-08-15 \
            | 2026-01-15 2026-04-15 2026-07-15 2026-08-15 | - | 2026-11-28 | QUARTERLY
          split majority: 2 monthly and 2 quarterly gaps \
            | 2 | 2026-01-15 2026-02-15 2026-03-15 2026-06-15 2026-09-15 \
            | 2026-01-15 2026-02-15 2026-03-15 2026-06-15 2026-09-15 | - | 2026-11-28 | OTHER
          exactly half is not a majority: 1 of 2 gaps | 2 | 2026-01-15 2026-02-15 2026-05-15 \
            | 2026-01-15 2026-02-15 2026-05-15 | - | 2026-11-28 | OTHER
          unclassified gaps only | 2 | 2026-01-15 2026-03-15 2026-05-15 \
            | 2026-01-15 2026-03-15 2026-05-15 | - | 2026-11-28 | OTHER
          matured: redemption the day before as-of, so the last dates | 2 | 2025-12-15 \
            | 2025-01-15 2025-04-15 2025-07-15 2025-10-15 2025-12-15 | 2025-12-15 | 2025-12-16 \
            | QUARTERLY
          matured with dates after redemption, so the last dates \
            | 2 | 2025-01-15 2025-02-15 2025-03-15 2025-04-15 2025-05-15 \
            | 2025-09-15 2025-12-15 2026-03-15 2026-06-15 2026-09-15 | 2025-03-31 | 2026-11-28 | QUARTERLY
          not matured: redemption on the as-of date, so the dates from as-of | 2 | 2025-12-15 \
            | 2025-01-15 2025-04-15 2025-07-15 2025-10-15 2025-12-15 | 2025-12-15 | 2025-12-15 | OTHER
          not matured without a redemption date, so the dates from as-of | 2 | 2025-12-15 \
            | 2025-01-15 2025-04-15 2025-07-15 2025-10-15 2025-12-15 | - | 2026-11-28 | OTHER
          end reached with the last date after as-of, so the last dates \
            | 2 | 2025-10-15 2025-12-15 \
            | 2025-01-15 2025-04-15 2025-07-15 2025-10-15 2025-12-15 | - | 2025-12-14 | QUARTERLY
          exactly half with unclassified gaps: 2 monthly of 4 gaps \
            | 2 | 2026-01-15 2026-02-15 2026-03-15 2026-05-15 2026-07-15 \
            | 2026-01-15 2026-02-15 2026-03-15 2026-05-15 2026-07-15 | - | 2026-11-28 | OTHER
          majority with an unclassified gap: 3 monthly of 4 gaps \
            | 2 | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-06-15 \
            | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-06-15 | - | 2026-11-28 | MONTHLY
          gap of 25 days is monthly | 2 | 2026-01-01 2026-01-26 | 2026-01-01 2026-01-26 | - | 2026-11-28 \
            | MONTHLY
          gap of 24 days is unclassified | 2 | 2026-01-01 2026-01-25 | 2026-01-01 2026-01-25 | - \
            | 2026-11-28 | OTHER
          gap of 375 days is yearly | 2 | 2026-01-01 2027-01-11 | 2026-01-01 2027-01-11 | - | 2026-11-28 \
            | YEARLY
          gap of 376 days is unclassified | 2 | 2026-01-01 2027-01-12 | 2026-01-01 2027-01-12 | - \
            | 2026-11-28 | OTHER
          """)
  void derivesTheInterestFrequency(
      String description,
      int distinctDateCount,
      @Nullable String datesFromAsOf,
      @Nullable String lastDates,
      @Nullable LocalDate redemptionDate,
      LocalDate asOfDate,
      InterestFrequency frequency) {
    InterestSchedule schedule =
        new InterestSchedule(distinctDateCount, dates(datesFromAsOf), dates(lastDates));

    assertThat(schedule.frequency(redemptionDate, asOfDate)).isEqualTo(frequency);
  }

  /**
   * The short final period: each case gives a bond's whole interest schedule, which {@link #loaded}
   * cuts into the two lists statement 3 of LLD section 20.9 loads for the as-of date. A final gap
   * ending on the redemption date is set aside only when it is shorter than the window of the class
   * holding a strict majority of the other gaps.
   */
  @ParameterizedTest(name = "{0}, as of {3}")
  @CsvSource(
      delimiter = '|',
      nullValues = "-",
      textBlock =
          """
          # case | whole schedule | redemption | as-of | frequency
          INE01CY077B7: 5 dates from as-of, before the end \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14 | 2026-12-14 \
            | 2026-08-15 | MONTHLY
          INE01CY077B7: 4 dates from as-of reach the end \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14 | 2026-12-14 \
            | 2026-10-15 | MONTHLY
          INE01CY077B7: 3 dates from as-of, gaps 30 and 13 \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14 | 2026-12-14 \
            | 2026-11-20 | MONTHLY
          INE01CY077B7: 2 dates from as-of, one gap of 13 days \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14 | 2026-12-14 \
            | 2026-12-13 | MONTHLY
          INE01CY077B7: on the redemption date no date follows, so one date from as-of \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14 | 2026-12-14 \
            | 2026-12-14 | OTHER
          INE01CY077B7: matured \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14 | 2026-12-14 \
            | 2026-12-15 | MONTHLY
          monthly, one regular gap and a 13-day stub | 2026-10-01 2026-11-01 2026-11-14 | 2026-11-14 \
            | 2026-10-15 | MONTHLY
          quarterly, one regular gap and a 20-day stub | 2026-03-31 2026-06-30 2026-07-20 \
            | 2026-07-20 | 2026-07-01 | QUARTERLY
          quarterly with a 30-day stub, inside the monthly window | 2026-03-31 2026-06-30 2026-07-30 \
            | 2026-07-30 | 2026-07-01 | QUARTERLY
          half-yearly, one regular gap and a 48-day stub | 2026-01-15 2026-07-15 2026-09-01 \
            | 2026-09-01 | 2026-08-01 | HALF_YEARLY
          half-yearly with a 92-day stub, inside the quarterly window \
            | 2025-07-15 2026-01-15 2026-04-17 | 2026-04-17 | 2026-02-01 | HALF_YEARLY
          long final period: 45 days after monthly, one regular gap \
            | 2026-10-01 2026-11-01 2026-12-16 | 2026-12-16 | 2026-11-20 | OTHER
          long final period: 45 days after monthly, three regular gaps \
            | 2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-16 | 2026-12-16 | 2026-11-20 | MONTHLY
          ended before as-of without a redemption date: one date from as-of \
            | 2026-07-15 2026-08-15 2026-09-15 2026-10-15 | - | 2026-11-28 | OTHER
          ended before as-of, redemption later: one date from as-of \
            | 2026-07-15 2026-08-15 2026-09-15 2026-10-15 | 2027-01-15 | 2026-11-28 | OTHER
          last date the day after as-of: the look-back \
            | 2026-07-15 2026-08-15 2026-09-15 2026-10-15 | - | 2026-10-14 | MONTHLY
          short first period: the look-back adds a 40-day gap \
            | 2026-02-19 2026-03-31 2026-06-30 | 2026-06-30 | 2026-05-01 | OTHER
          late change from monthly to one quarterly gap: the look-back reads the older class \
            | 2026-03-01 2026-04-01 2026-05-01 2026-06-01 2026-09-01 | 2026-09-01 | 2026-07-01 | MONTHLY
          irregular: gaps of 59 and 61 days | 2026-01-15 2026-03-15 2026-05-15 | 2026-05-15 \
            | 2026-04-01 | OTHER
          irregular before a 5-day stub: no majority to compare it with \
            | 2026-01-15 2026-03-15 2026-05-15 2026-05-20 | 2026-05-20 | 2026-04-01 | OTHER
          irregular before a stub: split monthly and quarterly gaps \
            | 2026-01-15 2026-02-15 2026-05-15 2026-05-20 | 2026-05-20 | 2026-04-01 | OTHER
          only a stub: one gap of 13 days | 2026-12-01 2026-12-14 | 2026-12-14 | 2026-12-13 | OTHER
          a short final gap not ending on the redemption date | 2026-10-01 2026-11-01 2026-11-14 \
            | 2026-12-01 | 2026-10-15 | OTHER
          a short final gap without a redemption date | 2026-10-01 2026-11-01 2026-11-14 | - \
            | 2026-10-15 | OTHER
          """)
  void readsShortFinalPeriodAsTheBondsClass(
      String description,
      String schedule,
      @Nullable LocalDate redemptionDate,
      LocalDate asOfDate,
      InterestFrequency frequency) {
    assertThat(loaded(dates(schedule), asOfDate).frequency(redemptionDate, asOfDate))
        .isEqualTo(frequency);
  }

  @Test
  void loadsTheDefectBondAsStatementThreeDoes() {
    List<LocalDate> schedule =
        dates("2026-08-01 2026-09-01 2026-10-01 2026-11-01 2026-12-01 2026-12-14");

    InterestSchedule loaded = loaded(schedule, LocalDate.parse("2026-12-13"));

    assertThat(loaded.distinctDateCount()).isEqualTo(2);
    assertThat(loaded.datesFromAsOf()).isEqualTo(dates("2026-12-01 2026-12-14"));
    assertThat(loaded.lastDates()).isEqualTo(schedule.subList(1, 6));
  }

  @Test
  void hasNoDatesWhenNone() {
    assertThat(InterestSchedule.NONE.frequency(null, LocalDate.parse("2026-11-28")))
        .isEqualTo(InterestFrequency.OTHER);
    assertThat(InterestSchedule.NONE.lastDates()).isEmpty();
  }

  @Test
  void rejectsMoreThanFiveDatesInOneList() {
    List<LocalDate> six =
        dates("2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-05-15 2026-06-15");
    List<LocalDate> five = six.subList(1, 6);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(2, six, five))
        .withMessage("At most 5 interest dates may be loaded per list");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(2, five, six))
        .withMessage("At most 5 interest dates may be loaded per list");
  }

  @Test
  void rejectsDatesThatAreNotDistinctAndAscending() {
    List<LocalDate> repeated = dates("2026-01-15 2026-01-15");
    List<LocalDate> descending = dates("2026-02-15 2026-01-15");
    List<LocalDate> ascending = dates("2026-01-15 2026-02-15");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(2, repeated, ascending))
        .withMessage("Interest dates must be distinct and ascending");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(2, ascending, descending))
        .withMessage("Interest dates must be distinct and ascending");
  }

  @ParameterizedTest(name = "count {0} with {1} last dates")
  @CsvSource({"0, 1", "1, 0", "2, 1", "1, 2", "3, 5", "-1, 0"})
  void rejectsCountThatDisagreesWithTheLastDates(int count, int lastDateCount) {
    List<LocalDate> last =
        dates("2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-05-15").subList(0, lastDateCount);
    List<LocalDate> fromAsOf =
        last.isEmpty() ? List.of() : last.subList(last.size() - 1, last.size());

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(count, fromAsOf, last))
        .withMessage("The interest date count must match the last dates");
  }

  @Test
  void rejectsExactlyOneEmptyList() {
    List<LocalDate> one = dates("2026-01-15");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(1, List.of(), one))
        .withMessage("Both interest date lists must be empty or neither");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new InterestSchedule(0, one, List.of()))
        .withMessage("Both interest date lists must be empty or neither");
  }

  @Test
  void keepsUnmodifiableCopiesOfTheDates() {
    List<LocalDate> fromAsOf = new ArrayList<>(dates("2026-01-15 2026-02-15"));
    List<LocalDate> last = new ArrayList<>(fromAsOf);

    InterestSchedule schedule = new InterestSchedule(2, fromAsOf, last);
    fromAsOf.clear();
    last.clear();

    assertThat(schedule.datesFromAsOf()).hasSize(2);
    assertThat(schedule.lastDates()).hasSize(2);
    assertThatThrownBy(() -> schedule.lastDates().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  /** Task D-1b: {@code of} builds the lists of statement 3 and so classifies as the copy does. */
  @ParameterizedTest(name = "{0}, as of {2}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          monthly | 2026-01-15 2026-02-15 2026-03-15 2026-04-15 2026-05-15 2026-06-15 2026-07-15 | 2026-04-20 | 2026-07-15
          quarterly | 2026-01-15 2026-04-15 2026-07-15 2026-10-15 2027-01-15 2027-04-15 | 2026-08-01 | 2027-04-15
          half-yearly | 2026-01-15 2026-07-15 2027-01-15 2027-07-15 2028-01-15 2028-07-15 | 2027-01-15 | 2028-07-15
          yearly | 2025-06-09 2026-06-08 2027-06-08 2028-06-08 2029-06-08 2030-06-08 | 2028-06-07 | 2030-06-08
          irregular | 2026-01-15 2026-02-01 2026-06-30 2026-07-04 2027-01-01 2028-05-05 | 2026-06-30 | 2028-05-05
          """)
  void buildsTheListsOfTheCopyLoadAndSoClassifiesAsTheCopyDoes(
      String name, String cell, LocalDate asOf, LocalDate redemption) {
    List<LocalDate> schedule = dates(cell);
    for (LocalDate asOfDate :
        List.of(asOf, schedule.getFirst().minusDays(1), schedule.getLast().plusDays(30))) {
      InterestSchedule built = InterestSchedule.of(schedule, asOfDate);

      assertThat(built).isEqualTo(loaded(schedule, asOfDate));
      assertThat(built.frequency(redemption, asOfDate))
          .isEqualTo(loaded(schedule, asOfDate).frequency(redemption, asOfDate));
    }
  }

  @Test
  void ofReadsNoDatesOneDateAndOnlyFutureDates() {
    LocalDate asOf = LocalDate.parse("2026-06-01");

    assertThat(InterestSchedule.of(List.of(), asOf)).isEqualTo(InterestSchedule.NONE);
    assertThat(InterestSchedule.of(dates("2026-12-01"), asOf))
        .isEqualTo(new InterestSchedule(1, dates("2026-12-01"), dates("2026-12-01")));
    assertThat(InterestSchedule.of(dates("2026-07-01 2026-08-01"), asOf).datesFromAsOf())
        .isEqualTo(dates("2026-07-01 2026-08-01"));
  }

  @Test
  void ofRefusesUnorderedAndDuplicateDates() {
    LocalDate asOf = LocalDate.parse("2026-06-01");

    assertThatIllegalArgumentException()
        .isThrownBy(() -> InterestSchedule.of(dates("2026-03-01 2026-02-01"), asOf));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> InterestSchedule.of(dates("2026-03-01 2026-03-01"), asOf));
  }

  /**
   * Returns what statement 3 of LLD section 20.9 loads from a whole ascending schedule for an as-of
   * date: the count capped at 2, up to 5 dates from the latest one on or before the as-of date
   * (from the first when none is), and the last up to 5 dates.
   */
  private static InterestSchedule loaded(List<LocalDate> schedule, LocalDate asOfDate) {
    int from = 0;
    for (int index = 0; index < schedule.size(); index++) {
      if (!schedule.get(index).isAfter(asOfDate)) {
        from = index;
      }
    }
    int max = InterestSchedule.MAX_DATES;
    return new InterestSchedule(
        Math.min(schedule.size(), InterestSchedule.MAX_COUNTED_DATES),
        schedule.subList(from, Math.min(from + max, schedule.size())),
        schedule.subList(Math.max(0, schedule.size() - max), schedule.size()));
  }

  /** Returns the space-separated ISO dates of a table cell; an empty cell has none. */
  private static List<LocalDate> dates(@Nullable String cell) {
    if (cell == null || cell.isBlank()) {
      return List.of();
    }
    return Arrays.stream(cell.strip().split("\\s+")).map(LocalDate::parse).toList();
  }
}
