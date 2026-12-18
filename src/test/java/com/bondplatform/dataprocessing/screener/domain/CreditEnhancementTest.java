package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-17, decision 0013: the credit-enhancement mark of LLD section 20.6. */
class CreditEnhancementTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "CRISIL AA (CE)",
        "CRISIL AA(CE)",
        "[ICRA]A+(CE) (Stable)",
        "IND AAA(SO)",
        "CARE BBB ( so )",
        "provisional crisil a (ce)"
      })
  void marksRatingsWithCeOrSoInBrackets(String text) {
    assertThat(CreditEnhancement.isMarked(text)).isTrue();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"CRISIL AA", "CE", "CRISIL AA CE", "[CE]", "(CEO)", "(SOLD)", ""})
  void doesNotMarkOtherText(String text) {
    assertThat(CreditEnhancement.isMarked(text)).isFalse();
  }

  @Test
  void bondIsCreditEnhancedWhenAnyCurrentRatingIsMarkedNotchedOrNot() {
    ScreenerRating plain = ScreenerRating.of("ICRA", "[ICRA]AA", null, null);
    ScreenerRating marked = ScreenerRating.of("CRISIL", "CRISIL AA (CE)", null, null);
    ScreenerRating withdrawn = ScreenerRating.of("CARE", "CARE A (CE); Withdrawn", null, null);

    assertThat(CreditEnhancement.anyMarked(List.of(plain, marked))).isTrue();
    assertThat(CreditEnhancement.anyMarked(List.of(plain, withdrawn))).isTrue();
    assertThat(CreditEnhancement.anyMarked(List.of(plain))).isFalse();
    assertThat(CreditEnhancement.anyMarked(List.of())).isFalse();
  }
}
