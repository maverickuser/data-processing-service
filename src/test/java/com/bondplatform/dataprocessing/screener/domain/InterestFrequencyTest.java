package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-14: the gap windows of the interest frequencies (LLD section 20.6). */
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

  @Test
  void listsTheAllowListInOrder() {
    assertThat(Arrays.stream(InterestFrequency.values()).map(InterestFrequency::name))
        .containsExactly("MONTHLY", "QUARTERLY", "HALF_YEARLY", "YEARLY", "AT_MATURITY", "OTHER");
  }
}
