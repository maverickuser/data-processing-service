package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Test case U-SCR-02, decision 0013: the close-price range of LLD section 20.7. */
class PriceRangeTest {

  @Test
  void wholeRangeIsInactiveAndMatchesEveryRowUnknownPriceIncluded() {
    assertThat(PriceRange.WHOLE.isActive()).isFalse();
    assertThat(PriceRange.WHOLE.matches(null)).isTrue();
    assertThat(PriceRange.WHOLE.matches(new BigDecimal("101234.56"))).isTrue();
  }

  @Test
  void activeRangeIncludesBothEndsAndDropsUnknownPrices() {
    PriceRange range = new PriceRange(new BigDecimal("1000"), new BigDecimal("100000.00"));

    assertThat(range.isActive()).isTrue();
    assertThat(range.matches(new BigDecimal("1000.00"))).isTrue();
    assertThat(range.matches(new BigDecimal("100000"))).isTrue();
    assertThat(range.matches(new BigDecimal("999.99"))).isFalse();
    assertThat(range.matches(new BigDecimal("100000.01"))).isFalse();
    assertThat(range.matches(null)).isFalse();
  }

  @Test
  void eitherEndAloneBoundsOneSide() {
    PriceRange atLeast = new PriceRange(new BigDecimal("1000"), null);
    PriceRange atMost = new PriceRange(null, new BigDecimal("1000"));

    assertThat(atLeast.matches(new BigDecimal("50000000"))).isTrue();
    assertThat(atLeast.matches(new BigDecimal("999"))).isFalse();
    assertThat(atMost.matches(BigDecimal.ZERO)).isTrue();
    assertThat(atMost.matches(new BigDecimal("1000.01"))).isFalse();
  }

  @Test
  void refusesNegativeOrReversedEnds() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PriceRange(new BigDecimal("-1"), null));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PriceRange(null, new BigDecimal("-0.01")));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PriceRange(new BigDecimal("2"), BigDecimal.ONE));
  }
}
