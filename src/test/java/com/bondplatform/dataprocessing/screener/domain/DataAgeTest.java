package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * Test case U-SCR-24, decision 0016: a date's age is the whole calendar days to the as-of date,
 * never negative, and stale only above 7 days; an unknown date has no age.
 */
class DataAgeTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-03-11");

  @Test
  void sevenDaysIsStillFreshAndEightIsStale() {
    assertThat(DataAge.of(AS_OF, AS_OF)).isEqualTo(new DataAge(0, false));
    assertThat(DataAge.of(AS_OF.minusDays(7), AS_OF)).isEqualTo(new DataAge(7, false));
    assertThat(DataAge.of(AS_OF.minusDays(8), AS_OF)).isEqualTo(new DataAge(8, true));
  }

  @Test
  void dateAfterTheAsOfDateIsZeroDaysOld() {
    assertThat(DataAge.of(AS_OF.plusDays(3), AS_OF)).isEqualTo(new DataAge(0, false));
  }

  @Test
  void monthYearAndLeapDayBoundariesCountCalendarDays() {
    // 2026 is not a leap year: 28 days to the end of February, then 1 more
    assertThat(DataAge.of(LocalDate.parse("2026-01-31"), LocalDate.parse("2026-03-01")))
        .isEqualTo(new DataAge(29, true));
    assertThat(DataAge.of(LocalDate.parse("2025-12-31"), LocalDate.parse("2026-01-01")))
        .isEqualTo(new DataAge(1, false));
    // 2028 is a leap year, so 29 February lies between
    assertThat(DataAge.of(LocalDate.parse("2028-02-28"), LocalDate.parse("2028-03-01")))
        .isEqualTo(new DataAge(2, false));
  }

  @Test
  void anUnknownDateHasNoAge() {
    assertThat(DataAge.of(null, AS_OF)).isNull();
  }

  @Test
  void theAsOfDateTurnsAtMidnightInKolkataSoTheAgeChangesByOneDay() {
    LocalDate lastTrade = LocalDate.parse("2026-03-03");
    LocalDate before = ScreenerCopy.asOfDateAt(Instant.parse("2026-03-10T18:29:59Z"));
    LocalDate after = ScreenerCopy.asOfDateAt(Instant.parse("2026-03-10T18:30:00Z"));

    assertThat(DataAge.of(lastTrade, before)).isEqualTo(new DataAge(7, false));
    assertThat(DataAge.of(lastTrade, after)).isEqualTo(new DataAge(8, true));
  }

  @Test
  void rejectsNegativeAgeOrStaleFlagThatDisagreesWithIt() {
    assertThatIllegalArgumentException().isThrownBy(() -> new DataAge(-1, false));
    assertThatIllegalArgumentException().isThrownBy(() -> new DataAge(7, true));
    assertThatIllegalArgumentException().isThrownBy(() -> new DataAge(8, false));
  }
}
