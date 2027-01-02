package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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

  // U-SCR-42 (decision 0032): the raw value may be kept beside TOO_CLOSE_TO_MATURITY
  @Test
  void tooCloseToMaturityFigureKeepsItsValueOrHasNone() {
    YieldFigure figure = YieldFigure.tooCloseToMaturity(new BigDecimal("0.3326"));

    assertThat(figure.value()).isEqualByComparingTo("0.3326");
    assertThat(figure.reason()).isEqualTo(YieldReason.TOO_CLOSE_TO_MATURITY);
    assertThat(YieldFigure.tooCloseToMaturity(null))
        .isEqualTo(YieldFigure.absent(YieldReason.TOO_CLOSE_TO_MATURITY));
  }

  // U-SCR-81: a hidden yield is never a percentage
  @Test
  void onlyShownFigureHasPercentRoundedHalfUp() {
    assertThat(YieldFigure.shown(new BigDecimal("0.072550000000")).shownPercent())
        .isEqualTo(new BigDecimal("7.26"));
    assertThat(YieldFigure.outOfRange(new BigDecimal("0.7")).shownPercent()).isNull();
    assertThat(YieldFigure.absent(YieldReason.NO_PRICE).shownPercent()).isNull();
  }

  @Test
  void rejectsNeitherValueNorReason() {
    assertThatThrownBy(() -> new YieldFigure(null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @EnumSource(
      value = YieldReason.class,
      names = {"OUT_OF_RANGE", "TOO_CLOSE_TO_MATURITY", "PRICE_BASIS_UNKNOWN"},
      mode = EnumSource.Mode.EXCLUDE)
  void rejectsValueWithAnyOtherReason(YieldReason reason) {
    assertThatThrownBy(() -> new YieldFigure(BigDecimal.ONE, reason))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // U-SCR-77 (decision 0041): the raw value is kept beside PRICE_BASIS_UNKNOWN
  @Test
  void priceBasisUnknownFigureKeepsItsValue() {
    YieldFigure figure = YieldFigure.priceBasisUnknown(new BigDecimal("0.0059"));

    assertThat(figure.value()).isEqualByComparingTo("0.0059");
    assertThat(figure.reason()).isEqualTo(YieldReason.PRICE_BASIS_UNKNOWN);
  }
}
