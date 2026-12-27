package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-YLD-07: the range rule, and the reasons the solver's outcomes map to. */
class YieldRangeTest {

  @ParameterizedTest(name = "{0} shown: {1}")
  @CsvSource({
    "-0.05, true",
    "-0.049999999999, true",
    "0, true",
    "0.50, true",
    "0.500000000000, true",
    "-0.050000100000, false",
    "0.500000100000, false",
    "-0.99, false",
    "9.99, false"
  })
  void showsFromMinusFiveToFiftyPercentInclusive(BigDecimal yield, boolean shown) {
    assertThat(YieldRange.isShown(yield)).isEqualTo(shown);
  }

  @Test
  void yieldReasonsAreThoseOfLldSections24And28() {
    assertThat(YieldReason.values())
        .extracting(Enum::name)
        .containsExactly(
            "NO_PRICE",
            "MATURED",
            "NO_CASH_FLOWS",
            "MISSING_FUTURE_AMOUNTS",
            "INCONSISTENT_SCHEDULE",
            "IRREGULAR_SCHEDULE",
            "NOT_CONVERGED",
            "OUT_OF_RANGE",
            "TOO_CLOSE_TO_MATURITY",
            "SCHEDULE_DIFFERS_FROM_TERMS",
            "PRICE_BASIS_UNKNOWN",
            "CALCULATION_ERROR",
            "NOT_YET_COMPUTED");
  }
}
