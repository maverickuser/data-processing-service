package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Test case U-SCR-14: the structure rules of LLD section 20.6, in their order: {@code ZERO_COUPON}
 * before {@code PART_REPAYMENT} before {@code NOT_KNOWN} before {@code REGULAR}.
 */
class StructureTest {

  @ParameterizedTest(name = "coupon {0}, partial redemption {1} -> {2}")
  @CsvSource(
      nullValues = "-",
      value = {
        "0, false, ZERO_COUPON",
        "0.00, false, ZERO_COUPON",
        "0, true, ZERO_COUPON",
        "8.94, true, PART_REPAYMENT",
        "-, true, PART_REPAYMENT",
        "-, false, NOT_KNOWN",
        "8.94, false, REGULAR",
        "0.01, false, REGULAR"
      })
  void appliesTheFirstRuleThatHolds(
      @Nullable BigDecimal couponRate, boolean hasPartialRedemption, Structure structure) {
    assertThat(Structure.of(couponRate, hasPartialRedemption)).isEqualTo(structure);
  }
}
