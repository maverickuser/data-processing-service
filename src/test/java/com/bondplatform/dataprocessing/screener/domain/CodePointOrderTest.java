package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Test case U-SCR-03: {@code C} collation is code-point order (LLD section 20.7). */
class CodePointOrderTest {

  @ParameterizedTest
  @CsvSource({"A, B, -1", "B, A, 1", "A, A, 0", "A, AB, -1", "AB, A, 1", "Z, a, -1"})
  void comparesByCodePoint(String left, String right, int sign) {
    assertThat(Integer.signum(CodePointOrder.compare(left, right))).isEqualTo(sign);
  }

  @Test
  void putsSupplementaryCharactersAfterTheBasicPlane() {
    String fullWidthA = "Ａ";
    String grinningFace = "😀";

    assertThat(fullWidthA.compareTo(grinningFace)).isPositive();
    assertThat(CodePointOrder.compare(fullWidthA, grinningFace)).isNegative();
  }
}
