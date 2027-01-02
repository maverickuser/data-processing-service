package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

/**
 * One of a bond's yield figures as stored (LLD section 24.1): a decimal yield (0.05 is 5%), a
 * reason it has no value, or, for {@link YieldReason#OUT_OF_RANGE}, {@link
 * YieldReason#TOO_CLOSE_TO_MATURITY} and {@link YieldReason#PRICE_BASIS_UNKNOWN}, both: the value
 * is stored and never sent. It lives beside {@link YieldReason} because {@code ScreenerBond}
 * carries one and {@code screener} may not depend on {@code bondyield}. A data condition is a
 * reason, never a value of 0.
 *
 * @param value the yield at scale 12, or {@code null}
 * @param reason why there is no shown value, or {@code null} for a shown one
 */
public record YieldFigure(@Nullable BigDecimal value, @Nullable YieldReason reason) {

  /**
   * Checks the pair.
   *
   * @throws IllegalArgumentException if both are missing, or both are present and the reason is not
   *     {@link YieldReason#OUT_OF_RANGE}, {@link YieldReason#TOO_CLOSE_TO_MATURITY} or {@link
   *     YieldReason#PRICE_BASIS_UNKNOWN}
   */
  public YieldFigure {
    if (value == null && reason == null) {
      throw new IllegalArgumentException("A yield figure needs a value or a reason");
    }
    if (value != null
        && reason != null
        && reason != YieldReason.OUT_OF_RANGE
        && reason != YieldReason.TOO_CLOSE_TO_MATURITY
        && reason != YieldReason.PRICE_BASIS_UNKNOWN) {
      throw new IllegalArgumentException(
          "Only OUT_OF_RANGE, TOO_CLOSE_TO_MATURITY and PRICE_BASIS_UNKNOWN come with a value");
    }
  }

  /**
   * Returns the yield as the API sends it; any reason hides it.
   *
   * @return the value times 100, rounded half up to 2 decimal places, or {@code null} with a reason
   */
  public @Nullable BigDecimal shownPercent() {
    return value == null || reason != null
        ? null
        : value.movePointRight(2).setScale(2, RoundingMode.HALF_UP);
  }

  /**
   * Returns a shown yield.
   *
   * @param value the yield
   * @return a figure with a value and no reason
   */
  public static YieldFigure shown(BigDecimal value) {
    return new YieldFigure(value, null);
  }

  /**
   * Returns a figure without a value.
   *
   * @param reason why there is none
   * @return a figure with a reason and no value
   */
  public static YieldFigure absent(YieldReason reason) {
    return new YieldFigure(null, reason);
  }

  /**
   * Returns a converged yield outside the shown range.
   *
   * @param value the yield, kept in the record and never sent
   * @return a figure with the value and {@link YieldReason#OUT_OF_RANGE}
   */
  public static YieldFigure outOfRange(BigDecimal value) {
    return new YieldFigure(value, YieldReason.OUT_OF_RANGE);
  }

  /**
   * Returns a figure of a price too close to the final redemption.
   *
   * @param value the converged yield, kept in the record and never sent, or {@code null} without
   *     one
   * @return a figure with the value and {@link YieldReason#TOO_CLOSE_TO_MATURITY}
   */
  public static YieldFigure tooCloseToMaturity(@Nullable BigDecimal value) {
    return new YieldFigure(value, YieldReason.TOO_CLOSE_TO_MATURITY);
  }

  /**
   * Returns a figure hidden because the price's basis is unknown.
   *
   * @param value the yield on the clean reading, kept in the record and never sent
   * @return a figure with the value and {@link YieldReason#PRICE_BASIS_UNKNOWN}
   */
  public static YieldFigure priceBasisUnknown(BigDecimal value) {
    return new YieldFigure(value, YieldReason.PRICE_BASIS_UNKNOWN);
  }
}
