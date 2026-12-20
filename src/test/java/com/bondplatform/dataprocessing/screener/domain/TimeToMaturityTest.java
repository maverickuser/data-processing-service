package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** U-SCR-27 (decision 0017). */
class TimeToMaturityTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-12-19");

  @ParameterizedTest
  @CsvSource({
    "2026-12-19, 0, DAYS",
    "2026-12-20, 1, DAYS",
    "2027-01-18, 30, DAYS",
    "2027-02-16, 59, DAYS",
    "2027-02-17, 1, MONTHS",
    "2027-12-18, 11, MONTHS",
    "2027-12-19, 1.0, YEARS",
    "2028-03-19, 1.3, YEARS",
    "2029-06-19, 2.5, YEARS",
    "2029-07-19, 2.6, YEARS",
    "2036-12-19, 10.0, YEARS"
  })
  void countsDaysThenMonthsThenYears(
      LocalDate redemption, BigDecimal value, TimeToMaturity.Unit unit) {
    assertThat(TimeToMaturity.of(redemption, AS_OF)).isEqualTo(new TimeToMaturity(value, unit));
  }

  @Test
  void isAbsentWithoutRedemptionDateOrOnceMatured() {
    assertThat(TimeToMaturity.of(null, AS_OF)).isNull();
    assertThat(TimeToMaturity.of(AS_OF.minusDays(1), AS_OF)).isNull();
  }
}
