package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import java.math.BigDecimal;

/**
 * No negative yield is shown (LLD section 24.6, decision 0035): each shown figure below zero
 * becomes {@code OUT_OF_RANGE}, keeping its value, which is stored and never sent. Zero is shown.
 * It is apart from {@link YieldRange} on purpose: the range step of {@link PriceBasisDecider} reads
 * the calculator's reasons, so a rule inside the calculator would move price-basis decisions. It
 * reads no price and no clock. Pure.
 */
public final class NegativeYieldRule {

  private NegativeYieldRule() {}

  /**
   * Applies the rule to one calculated record. A figure that already has a reason is kept.
   *
   * @param record the record as {@link BondYieldCalculator} built it
   * @return the record with the rule applied, or {@code record} itself when no shown figure is
   *     below zero
   */
  public static BondYieldRecord applyTo(BondYieldRecord record) {
    if (!isSubject(record.xirr())
        && !isSubject(record.streetYield())
        && !isSubject(record.vwapYield())) {
      return record;
    }
    return record.withFigures(
        replaced(record.xirr()), replaced(record.streetYield()), replaced(record.vwapYield()));
  }

  /** Whether the figure is shown and below zero. */
  private static boolean isSubject(YieldFigure figure) {
    BigDecimal value = figure.value();
    return figure.reason() == null && value != null && value.signum() < 0;
  }

  private static YieldFigure replaced(YieldFigure figure) {
    BigDecimal value = figure.value();
    return value != null && isSubject(figure) ? YieldFigure.outOfRange(value) : figure;
  }
}
