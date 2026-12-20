package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigInteger;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** U-SCR-28, decision 0018: a volume window's days and the reader's volume range. */
class VolumeWindowTest {

  private static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");

  @ParameterizedTest
  @CsvSource({
    "2026-10-01, 2026-10-31, 2026-10-01, 2026-10-31",
    "2026-11-01,           , 2026-11-01, 2026-11-27",
    "          , 2026-10-31, 2026-08-01, 2026-10-31",
    "2020-01-01, 2030-01-01, 2025-11-28, 2026-11-27",
    "2020-01-01, 2020-02-01, 2025-11-28, 2025-11-28",
    "2027-01-01,           , 2026-11-27, 2026-11-27",
    "2027-01-01, 2027-02-01, 2026-11-27, 2026-11-27",
  })
  void movesChosenDaysIntoTheMonthsHeld(
      LocalDate from, LocalDate to, LocalDate first, LocalDate last) {
    assertThat(new VolumeWindow(null, from, to).days(ANCHOR))
        .isEqualTo(new VolumeWindow.Days(first, last));
  }

  @Test
  void endsPeriodsOnTheAnchorDate() {
    assertThat(VolumeWindow.of(VolumePeriod.ONE_WEEK).days(ANCHOR))
        .isEqualTo(new VolumeWindow.Days(LocalDate.parse("2026-11-21"), ANCHOR));
  }

  @Test
  void refusesWindowsOfBothKindsNeitherOrReversed() {
    assertThatIllegalArgumentException().isThrownBy(() -> new VolumeWindow(null, null, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new VolumeWindow(VolumePeriod.ONE_WEEK, ANCHOR, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new VolumeWindow(null, ANCHOR, ANCHOR.minusDays(1)));
  }

  @Test
  void countsBarsWithinTheRangeWithEndsIncludedButNeverEmptyBars() {
    VolumeRange range = new VolumeRange(BigInteger.ZERO, BigInteger.TEN);

    assertThat(range.contains(BigInteger.ONE)).isTrue();
    assertThat(range.contains(BigInteger.TEN)).isTrue();
    assertThat(range.contains(BigInteger.valueOf(11))).isFalse();
    assertThat(range.contains(BigInteger.ZERO)).isFalse();
    assertThat(new VolumeRange(BigInteger.TEN, null).contains(BigInteger.ONE)).isFalse();
    assertThatIllegalArgumentException().isThrownBy(() -> new VolumeRange(null, null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new VolumeRange(BigInteger.TEN, BigInteger.ONE));
  }
}
