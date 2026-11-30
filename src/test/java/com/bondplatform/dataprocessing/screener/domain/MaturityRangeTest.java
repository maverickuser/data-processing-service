package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-02 and acceptance AC-6: the maturity range of LLD section 20.7. */
class MaturityRangeTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  @ParameterizedTest
  @CsvSource({"0, 10, false", "0.00, 10.0, false", "0, 9.75, true", "0.25, 10, true", "0, 1, true"})
  void isActiveUnlessWhole(String min, String max, boolean active) {
    assertThat(range(min, max).isActive()).isEqualTo(active);
  }

  @ParameterizedTest
  @CsvSource({"0.1, 10", "-0.25, 10", "0, 10.25", "0, 3.3", "5, 4"})
  void rejectsOffGridOutOfRangeOrReversed(String min, String max) {
    assertThatIllegalArgumentException().isThrownBy(() -> range(min, max));
  }

  @Test
  void boundsAreWholeCalendarMonthsFromTheAsOfDate() {
    MaturityRange range = range("0.25", "1.5");

    assertThat(range.earliest(AS_OF)).isEqualTo(LocalDate.parse("2027-02-28"));
    assertThat(range.latest(AS_OF)).isEqualTo(LocalDate.parse("2028-05-30"));
  }

  @Test
  void hasNoUpperBoundAtTen() {
    MaturityRange range = range("2", "10");

    assertThat(range.earliest(AS_OF)).isEqualTo(LocalDate.parse("2028-11-30"));
    assertThat(range.latest(AS_OF)).isNull();
  }

  @Test
  void neverStartsBeforeTheAsOfDate() {
    assertThat(range("0", "1").earliest(AS_OF)).isEqualTo(AS_OF);
  }

  private static MaturityRange range(String min, String max) {
    return new MaturityRange(new BigDecimal(min), new BigDecimal(max));
  }
}
