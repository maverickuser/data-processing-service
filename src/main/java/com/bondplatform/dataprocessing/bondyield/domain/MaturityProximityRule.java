package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/**
 * The proximity rule of LLD section 24.5 (decision 0032): when a record settles close to the bond's
 * final redemption, annualising the small gap between price and redemption value makes the yield
 * mostly noise, so no figure is shown. Each of the three figures is decided on its own. It reads no
 * price and no clock. Pure.
 */
public final class MaturityProximityRule {

  /** A figure needs at least this many calendar days from settlement to the final redemption. */
  public static final int MINIMUM_DAYS = 91;

  private MaturityProximityRule() {}

  /**
   * Applies the rule to one calculated record. A figure that is shown or {@code OUT_OF_RANGE}
   * becomes {@code TOO_CLOSE_TO_MATURITY}, keeping its value if it has one; every other reason is
   * kept.
   *
   * @param record the record as {@link BondYieldCalculator} built it
   * @return the record with the rule applied, or {@code record} itself when it is not within
   *     {@value #MINIMUM_DAYS} days
   * @throws IllegalStateException if a shown or {@code OUT_OF_RANGE} figure has no final redemption
   *     date to be measured against (a defect)
   */
  public static BondYieldRecord applyTo(BondYieldRecord record) {
    if (!isSubject(record.xirr())
        && !isSubject(record.streetYield())
        && !isSubject(record.vwapYield())) {
      return record;
    }
    @Nullable LocalDate redemption = record.finalRedemptionDate();
    if (redemption == null) {
      throw new IllegalStateException("A computed yield figure needs a final redemption date");
    }
    if (ChronoUnit.DAYS.between(record.settlementDate(), redemption) >= MINIMUM_DAYS) {
      return record;
    }
    return record.withFigures(
        replaced(record.xirr()), replaced(record.streetYield()), replaced(record.vwapYield()));
  }

  /** Whether the rule replaces this figure: it is shown, or out of the shown range. */
  private static boolean isSubject(YieldFigure figure) {
    return figure.reason() == null || figure.reason() == YieldReason.OUT_OF_RANGE;
  }

  private static YieldFigure replaced(YieldFigure figure) {
    return isSubject(figure) ? YieldFigure.tooCloseToMaturity(figure.value()) : figure;
  }
}
