package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test cases U-SCR-14 (a row is matured when its redemption date is before the as-of date) and
 * U-SCR-06 (a maturity bound of {@code y} years is the as-of date plus {@code 12·y} calendar
 * months).
 */
class MaturityTest {

  @ParameterizedTest(name = "redemption {0}, as-of {1} -> matured {2}")
  @CsvSource(
      nullValues = "-",
      value = {
        "2026-11-27, 2026-11-28, true",
        "2020-01-01, 2026-11-28, true",
        "2026-11-28, 2026-11-28, false",
        "2026-11-29, 2026-11-28, false",
        "-, 2026-11-28, false"
      })
  void isMaturedOnlyWhenRedemptionIsBeforeTheAsOfDate(
      @Nullable LocalDate redemptionDate, LocalDate asOfDate, boolean matured) {
    assertThat(Maturity.isMatured(redemptionDate, asOfDate)).isEqualTo(matured);
  }

  @ParameterizedTest(name = "{1} years from {0} -> {2}")
  @CsvSource({
    "2026-11-28, 0, 2026-11-28",
    "2026-11-28, 0.25, 2027-02-28",
    "2026-11-30, 0.25, 2027-02-28",
    "2027-11-29, 0.25, 2028-02-29",
    "2026-11-28, 0.50, 2027-05-28",
    "2026-11-28, 1.75, 2028-08-28",
    "2028-02-29, 1, 2029-02-28",
    "2026-11-28, 10.00, 2036-11-28"
  })
  void boundAddsTwelveTimesTheYearsInCalendarMonths(
      LocalDate asOfDate, BigDecimal years, LocalDate bound) {
    assertThat(Maturity.bound(asOfDate, years)).isEqualTo(bound);
  }

  @ParameterizedTest(name = "{0} years")
  @CsvSource({"0.1", "0.3", "-0.25"})
  void boundRefusesYearsThatAreNotWholeMonths(BigDecimal years) {
    assertThatThrownBy(() -> Maturity.bound(LocalDate.parse("2026-11-28"), years))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
