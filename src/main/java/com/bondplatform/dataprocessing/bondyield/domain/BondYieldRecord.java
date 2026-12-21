package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The stored yield record of one daily market summary, the columns of {@code security_yields} (LLD
 * section 22.1) without {@code computed_at}. The constructor enforces the invariants of migration
 * V15, so a defect in the calculation is refused here, becomes a {@code CALCULATION_ERROR} record
 * in the application layer, and never reaches the database as a constraint violation.
 *
 * @param isin the security
 * @param tradeDate the trade date
 * @param exchangeName the exchange
 * @param calculationVersion the version of the calculation, 1 or more
 * @param settlementDate the settlement date of the trade
 * @param cleanPrice the close price used, or {@code null}
 * @param accruedInterest the accrued interest in paise, or {@code null} without cash flows
 * @param dirtyPrice the clean price plus the accrued interest, or {@code null}
 * @param vwapPrice the turnover over the volume in paise, or {@code null}
 * @param streetYieldCompounding the compounding the street yield used, or {@code null} when none
 *     was attempted
 * @param xirr the headline yield
 * @param streetYield the street yield
 * @param vwapYield the yield at the volume-weighted price
 */
public record BondYieldRecord(
    Isin isin,
    LocalDate tradeDate,
    String exchangeName,
    int calculationVersion,
    LocalDate settlementDate,
    @Nullable BigDecimal cleanPrice,
    @Nullable BigDecimal accruedInterest,
    @Nullable BigDecimal dirtyPrice,
    @Nullable BigDecimal vwapPrice,
    @Nullable StreetCompounding streetYieldCompounding,
    YieldFigure xirr,
    YieldFigure streetYield,
    YieldFigure vwapYield) {

  private static final int PAISE_SCALE = 2;

  /**
   * Checks the invariants of V15.
   *
   * @throws IllegalArgumentException if the version is below 1, a price is negative, the accrued
   *     interest or the VWAP price has more than 2 decimal places, the dirty price is not the clean
   *     price plus the accrued interest, or a figure carries a reason its column does not allow
   *     ({@code IRREGULAR_SCHEDULE} for the XIRR and VWAP figures, {@code NOT_YET_COMPUTED} for
   *     any)
   */
  public BondYieldRecord {
    require(calculationVersion >= 1, "calculation version");
    require(cleanPrice == null || cleanPrice.signum() >= 0, "clean price");
    require(accruedInterest == null || accruedInterest.scale() <= PAISE_SCALE, "accrued interest");
    require(
        vwapPrice == null || (vwapPrice.signum() >= 0 && vwapPrice.scale() <= PAISE_SCALE),
        "VWAP price");
    require(
        dirtyPrice == null
            || cleanPrice == null
            || accruedInterest == null
            || dirtyPrice.compareTo(cleanPrice.add(accruedInterest)) == 0,
        "dirty price");
    require(isStorable(xirr, false), "XIRR reason");
    require(isStorable(streetYield, true), "street yield reason");
    require(isStorable(vwapYield, false), "VWAP yield reason");
  }

  /**
   * Builds the record of a summary whose calculation failed: every figure is {@code
   * CALCULATION_ERROR} and nothing else is stored.
   *
   * @param prices the summary
   * @param settlementDate the settlement date of its trade
   * @return the record, at the current calculation version
   */
  public static BondYieldRecord failed(YieldPrices prices, LocalDate settlementDate) {
    YieldFigure error = YieldFigure.absent(YieldReason.CALCULATION_ERROR);
    return new BondYieldRecord(
        prices.isin(),
        prices.tradeDate(),
        prices.exchangeName(),
        BondYieldCalculator.VERSION,
        settlementDate,
        null,
        null,
        null,
        null,
        null,
        error,
        error,
        error);
  }

  private static boolean isStorable(YieldFigure figure, boolean mayBeIrregular) {
    YieldReason reason = figure.reason();
    return reason != YieldReason.NOT_YET_COMPUTED
        && (mayBeIrregular || reason != YieldReason.IRREGULAR_SCHEDULE);
  }

  private static void require(boolean holds, String what) {
    if (!holds) {
      throw new IllegalArgumentException("Invalid yield record: " + what);
    }
  }
}
