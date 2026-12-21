package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * One bond's stored yield record for its last trade date, as the bond details read it (LLD section
 * 20.12, decision 0020): every column of {@code security_yields} beyond its key, at its stored
 * scale. Without a stored record every figure is {@link YieldReason#NOT_YET_COMPUTED} and every
 * other value is {@code null} ({@link #notYetComputed()}), so the value of a bond is never {@code
 * null}.
 *
 * @param calculationVersion the version of the calculation that stored it, or {@code null} without
 *     a record
 * @param settlementDate the settlement date of the trade, or {@code null} without a record
 * @param cleanPrice the close price used, or {@code null}
 * @param accruedInterest the accrued interest in paise, negative when ex-interest, or {@code null}
 * @param dirtyPrice the clean price plus the accrued interest, or {@code null}
 * @param vwapPrice the volume-weighted price in paise, or {@code null}
 * @param streetYieldCompounding the compounding of the street yield, or {@code null} when none was
 *     attempted
 * @param xirr the headline yield
 * @param streetYield the street yield
 * @param vwapYield the yield at the volume-weighted price
 * @param computedAt when the record was stored, or {@code null} without a record
 */
public record BondYield(
    @Nullable Integer calculationVersion,
    @Nullable LocalDate settlementDate,
    @Nullable BigDecimal cleanPrice,
    @Nullable BigDecimal accruedInterest,
    @Nullable BigDecimal dirtyPrice,
    @Nullable BigDecimal vwapPrice,
    @Nullable YieldCompounding streetYieldCompounding,
    YieldFigure xirr,
    YieldFigure streetYield,
    YieldFigure vwapYield,
    @Nullable Instant computedAt) {

  /**
   * Returns the value of a bond whose last summary has no stored record yet.
   *
   * @return every figure {@link YieldReason#NOT_YET_COMPUTED}, everything else {@code null}
   */
  public static BondYield notYetComputed() {
    YieldFigure none = YieldFigure.absent(YieldReason.NOT_YET_COMPUTED);
    return new BondYield(null, null, null, null, null, null, null, none, none, none, null);
  }

  /** Returns whether the headline yield has a shown value, which is when its reason is absent. */
  public boolean available() {
    return xirr.reason() == null;
  }
}
