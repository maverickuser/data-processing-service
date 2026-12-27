package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * No yield is shown when it rests on an unproven price basis (LLD section 24.6, decision 0041). A
 * figure becomes {@code PRICE_BASIS_UNKNOWN}, keeping its value, when all hold: the record's basis
 * is {@code CLEAN} by {@code DEFAULT}; the bond has a coupon rate; the shown figure is more than 3
 * percentage points below it; and the same figure of the {@code DIRTY} reading is shown and more
 * than 3 points above the {@code CLEAN} one (not above the coupon). Each figure is decided on its
 * own. Like {@link NegativeYieldRule} it is apart from the calculator, so no price-basis decision
 * reads it. It reads no price and no clock. Pure.
 */
public final class PriceBasisUnknownRule {

  /** 3 percentage points as a decimal yield; a gap of exactly this is not more. */
  private static final BigDecimal MARGIN = new BigDecimal("0.03");

  private PriceBasisUnknownRule() {}

  /**
   * Tells whether any figure of a record could be hidden, so that the {@code DIRTY} reading is only
   * calculated when it can matter.
   *
   * @param record the record after {@link NegativeYieldRule} and {@link MaturityProximityRule}
   * @param couponRate the bond's coupon rate as a decimal, or {@code null}
   * @return whether the basis is {@code CLEAN} by {@code DEFAULT} and a shown figure is more than 3
   *     points below the coupon rate
   */
  public static boolean needsDirtyReading(BondYieldRecord record, @Nullable BigDecimal couponRate) {
    return record.priceBasis() == PriceBasis.CLEAN
        && record.priceBasisSource() == PriceBasisSource.DEFAULT
        && couponRate != null
        && (isFarBelow(record.xirr(), couponRate)
            || isFarBelow(record.streetYield(), couponRate)
            || isFarBelow(record.vwapYield(), couponRate));
  }

  /**
   * Applies the rule to one record.
   *
   * @param record the record after {@link NegativeYieldRule} and {@link MaturityProximityRule}; a
   *     figure that already has a reason is kept
   * @param couponRate the bond's coupon rate as a decimal, or {@code null}
   * @param dirty the record {@link BondYieldCalculator} builds for the same summary and inputs on a
   *     {@code DIRTY} basis; a figure it does not show hides nothing
   * @return the record with the rule applied, or {@code record} itself when it cannot apply
   */
  public static BondYieldRecord applyTo(
      BondYieldRecord record, @Nullable BigDecimal couponRate, BondYieldRecord dirty) {
    if (couponRate == null || !needsDirtyReading(record, couponRate)) {
      return record;
    }
    return record.withFigures(
        decided(record.xirr(), dirty.xirr(), couponRate),
        decided(record.streetYield(), dirty.streetYield(), couponRate),
        decided(record.vwapYield(), dirty.vwapYield(), couponRate));
  }

  /** Whether the figure is shown and more than the margin below the coupon rate. */
  private static boolean isFarBelow(YieldFigure figure, BigDecimal couponRate) {
    BigDecimal value = figure.value();
    return figure.reason() == null
        && value != null
        && value.compareTo(couponRate.subtract(MARGIN)) < 0;
  }

  private static YieldFigure decided(YieldFigure clean, YieldFigure dirty, BigDecimal couponRate) {
    BigDecimal value = clean.value();
    BigDecimal other = dirty.value();
    if (value == null
        || other == null
        || dirty.reason() != null
        || !isFarBelow(clean, couponRate)
        || other.subtract(value).compareTo(MARGIN) <= 0) {
      return clean;
    }
    return YieldFigure.priceBasisUnknown(value);
  }
}
