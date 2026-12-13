package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-SCR-14: the gap windows of the interest frequencies and the gaps shorter than them
 * (LLD section 20.6).
 */
class InterestFrequencyTest {

  @ParameterizedTest(name = "{0} days -> {1}")
  @CsvSource(
      nullValues = "-",
      value = {
        "0, -",
        "24, -",
        "25, MONTHLY",
        "30, MONTHLY",
        "35, MONTHLY",
        "36, -",
        "84, -",
        "85, QUARTERLY",
        "97, QUARTERLY",
        "98, -",
        "174, -",
        "175, HALF_YEARLY",
        "190, HALF_YEARLY",
        "191, -",
        "354, -",
        "355, YEARLY",
        "375, YEARLY",
        "376, -",
        "730, -",
        "-1, -"
      })
  void classifiesEachGapByItsWindowWithBothEdgesIncluded(
      long gapDays, @Nullable InterestFrequency frequency) {
    assertThat(InterestFrequency.forGap(gapDays).orElse(null)).isEqualTo(frequency);
  }

  /** The short final period of LLD section 20.6: a gap below a periodic window, edges included. */
  @ParameterizedTest(name = "{0} before {1} days -> {2}")
  @CsvSource({
    "MONTHLY, 24, true",
    "MONTHLY, 25, false",
    "MONTHLY, 40, false",
    "QUARTERLY, 30, true",
    "QUARTERLY, 84, true",
    "QUARTERLY, 85, false",
    "HALF_YEARLY, 174, true",
    "HALF_YEARLY, 175, false",
    "YEARLY, 354, true",
    "YEARLY, 355, false",
    "AT_MATURITY, -1, false",
    "AT_MATURITY, 1, false",
    "OTHER, -1, false",
    "OTHER, 1, false"
  })
  void startsItsWindowAfterShorterGaps(
      InterestFrequency frequency, long gapDays, boolean startsAfter) {
    assertThat(frequency.windowStartsAfter(gapDays)).isEqualTo(startsAfter);
  }

  @Test
  void listsTheAllowListInOrder() {
    assertThat(Arrays.stream(InterestFrequency.values()).map(InterestFrequency::name))
        .containsExactly("MONTHLY", "QUARTERLY", "HALF_YEARLY", "YEARLY", "AT_MATURITY", "OTHER");
  }
}
