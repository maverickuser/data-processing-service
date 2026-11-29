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
 * rule, business-day shifts, window edges and the matured window.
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
          fewer than 2 window dates: only the last date is on or after as-of \
            | 2 | 2026-12-15 | 2026-08-15 2026-09-15 2026-10-15 2026-11-15 2026-12-15 | 2027-01-15 \
            | 2026-11-28 | OTHER
          two window dates give one gap | 2 | 2026-11-15 2026-12-15 \
            | 2026-08-15 2026-09-15 2026-10-15 2026-11-15 2026-12-15 | 2026-12-15 | 2026-11-28 | MONTHLY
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
          not matured: redemption on the as-of date, so the dates from as-of | 2 | 2025-12-15 \
            | 2025-01-15 2025-04-15 2025-07-15 2025-10-15 2025-12-15 | 2025-12-15 | 2025-12-15 | OTHER
          not matured without a redemption date, so the dates from as-of | 2 | 2025-12-15 \
            | 2025-01-15 2025-04-15 2025-07-15 2025-10-15 2025-12-15 | - | 2026-11-28 | OTHER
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

  /** Returns the space-separated ISO dates of a table cell; an empty cell has none. */
  private static List<LocalDate> dates(@Nullable String cell) {
    if (cell == null || cell.isBlank()) {
      return List.of();
    }
    return Arrays.stream(cell.strip().split("\\s+")).map(LocalDate::parse).toList();
  }
}
