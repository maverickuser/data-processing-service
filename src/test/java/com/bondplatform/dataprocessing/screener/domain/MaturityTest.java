package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-14: a row is matured when its redemption date is before the as-of date. */
class MaturityTest {

  @ParameterizedTest(name = "redemption {0}, as-of {1} -> matured {2}")
  @CsvSource(
      nullValues = "-",
      value = {
        "2026-11-27, 2026-11-28, true",
        "2020-01-01, 2026-11-28, true",
        "2026-11-28, 2026-11-28, false",
        "2026-11-29, 2026-11-28, false",
        "-, 2026-11-28, false"
      })
  void isMaturedOnlyWhenRedemptionIsBeforeTheAsOfDate(
      @Nullable LocalDate redemptionDate, LocalDate asOfDate, boolean matured) {
    assertThat(Maturity.isMatured(redemptionDate, asOfDate)).isEqualTo(matured);
  }
}
