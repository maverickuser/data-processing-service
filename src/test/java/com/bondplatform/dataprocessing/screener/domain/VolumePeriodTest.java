package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-13: the traded-volume periods and their windows (LLD sections 20.6, 20.7). */
class VolumePeriodTest {

  @Test
  void listsTheAllowListInOrder() {
    assertThat(Arrays.stream(VolumePeriod.values()).map(VolumePeriod::wireName))
        .containsExactly(
            "1D", "1W", "1M", "2M", "3M", "4M", "5M", "6M", "7M", "8M", "9M", "10M", "11M", "12M");
  }

  @ParameterizedTest(name = "{0} before {1} -> {2}")
  @CsvSource({
    "1D, 2026-11-27, 2026-11-26",
    "1W, 2026-11-27, 2026-11-20",
    "1M, 2026-11-27, 2026-10-27",
    "1M, 2026-03-31, 2026-02-28",
    "1M, 2024-03-31, 2024-02-29",
    "6M, 2026-08-31, 2026-02-28",
    "12M, 2024-02-29, 2023-02-28",
    "12M, 2026-11-27, 2025-11-27"
  })
  void startsTheWindowOnePeriodBeforeTheAnchor(
      String wireName, LocalDate anchor, LocalDate windowStart) {
    VolumePeriod period = VolumePeriod.forWireName(wireName).orElseThrow();

    assertThat(period.wireName()).isEqualTo(wireName);
    assertThat(period.windowStartExclusive(anchor)).isEqualTo(windowStart);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "1d", "13M", "0M", " 1M", "ONE_MONTH", "1Y"})
  void findsNoPeriodForAnyOtherName(String wireName) {
    assertThat(VolumePeriod.forWireName(wireName)).isEmpty();
  }
}
