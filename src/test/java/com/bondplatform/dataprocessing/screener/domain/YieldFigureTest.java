package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Test case U-YLD-02 (never a value of 0 for a reason): the pair rules of {@link YieldFigure}. */
class YieldFigureTest {

  @Test
  void shownFigureHasValueAndNoReason() {
    YieldFigure figure = YieldFigure.shown(new BigDecimal("0.101"));

    assertThat(figure.value()).isEqualByComparingTo("0.101");
    assertThat(figure.reason()).isNull();
  }

  @Test
  void absentFigureHasReasonAndNoValue() {
    YieldFigure figure = YieldFigure.absent(YieldReason.MATURED);

    assertThat(figure.value()).isNull();
    assertThat(figure.reason()).isEqualTo(YieldReason.MATURED);
  }

  @Test
  void outOfRangeFigureKeepsItsValue() {
    YieldFigure figure = YieldFigure.outOfRange(new BigDecimal("0.7"));

    assertThat(figure.value()).isEqualByComparingTo("0.7");
    assertThat(figure.reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
  }

  @Test
  void rejectsNeitherValueNorReason() {
    assertThatThrownBy(() -> new YieldFigure(null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsValueWithReasonOtherThanOutOfRange() {
    assertThatThrownBy(() -> new YieldFigure(BigDecimal.ONE, YieldReason.NOT_CONVERGED))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
