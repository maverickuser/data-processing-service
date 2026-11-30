package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-02 and acceptance AC-5: the coupon range of LLD section 20.7. */
class CouponRangeTest {

  @ParameterizedTest
  @CsvSource({
    "0, 16, false",
    "0.00, 16.0, false",
    "0, 15.75, true",
    "0.25, 16, true",
    "8, 8, true"
  })
  void isActiveUnlessWhole(String min, String max, boolean active) {
    assertThat(range(min, max).isActive()).isEqualTo(active);
  }

  @ParameterizedTest
  @CsvSource({"0.1, 16", "-0.25, 16", "0, 16.25", "0, 7.3", "9, 8", "16.5, 17"})
  void rejectsOffGridOutOfRangeOrReversed(String min, String max) {
    assertThatIllegalArgumentException().isThrownBy(() -> range(min, max));
  }

  @ParameterizedTest
  @CsvSource({
    "7, 8, 7, true",
    "7, 8, 8.00, true",
    "7, 8, 6.99, false",
    "7, 8, 8.01, false",
    "7, 16, 23.5, true",
    "7, 16, 6.5, false",
    "0, 15.75, 15.76, false"
  })
  void matchesWithOpenTopAtSixteen(String min, String max, String coupon, boolean matches) {
    assertThat(range(min, max).matches(new BigDecimal(coupon))).isEqualTo(matches);
  }

  @ParameterizedTest
  @CsvSource({"0, 16, true", "0, 15.75, false", "0.25, 16, false"})
  void dropsUnknownCouponOnlyWhenActive(String min, String max, boolean matches) {
    assertThat(range(min, max).matches(null)).isEqualTo(matches);
  }

  private static CouponRange range(String min, String max) {
    return new CouponRange(new BigDecimal(min), new BigDecimal(max));
  }
}
