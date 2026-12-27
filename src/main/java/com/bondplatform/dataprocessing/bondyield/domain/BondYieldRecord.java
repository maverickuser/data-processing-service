package com.bondplatform.dataprocessing.bondyield.domain;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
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
 * @param priceBasis the basis the close was read on (since version 2), or {@code null} on a version
 *     1 record
 * @param priceBasisSource what decided that basis, {@code null} exactly when the basis is
 * @param partialAsFinal whether the cash flows were built on a promoted partial final redemption
 *     (version 3, LLD section 24.3 step 5.3); counted for the logs, never stored or sent
 * @param scaledAmounts whether they were built on issue-level amounts scaled to one bond (step
 *     5.0); counted for the logs, never stored or sent
 * @param lowRedemptionTotal whether the figures are {@code MISSING_FUTURE_AMOUNTS} for a redemption
 *     total below half the face value (step 5.5); counted for the logs, never stored or sent
 * @param finalRedemptionDate the due date of the final redemption the figures were built on
 *     (version 4, LLD section 24.1), or {@code null} when no cash flows were built; read by {@link
 *     MaturityProximityRule}, never stored or sent
 * @param scheduleRepair what the schedule check did (LLD section 28.4) or the derived repayment
 *     (section 30.4), or {@code null}
 * @param unitRedemption whether the figures were built on a redemption read as the face value (step
 *     5.0, second pass (b)); counted for the logs, never stored or sent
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
    YieldFigure vwapYield,
    @Nullable PriceBasis priceBasis,
    @Nullable PriceBasisSource priceBasisSource,
    boolean partialAsFinal,
    boolean scaledAmounts,
    boolean lowRedemptionTotal,
    @Nullable LocalDate finalRedemptionDate,
    @Nullable ScheduleRepair scheduleRepair,
    boolean unitRedemption) {

  private static final int PAISE_SCALE = 2;

  /**
   * Checks the invariants of V15.
   *
   * @throws IllegalArgumentException if the version is below 1, a price is negative, the accrued
   *     interest or the VWAP price has more than 2 decimal places, the dirty price is not the clean
   *     price plus the accrued interest, or a figure carries a reason its column does not allow
   *     ({@code IRREGULAR_SCHEDULE} for the XIRR and VWAP figures, {@code NOT_YET_COMPUTED} for
   *     any), or the price basis and its source are not both set from version 2 on and both {@code
   *     null} before it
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
    require(
        (priceBasis == null) == (priceBasisSource == null)
            && (priceBasis != null) == (calculationVersion >= 2),
        "price basis");
    require(isStorable(xirr, false), "XIRR reason");
    require(isStorable(streetYield, true), "street yield reason");
    require(isStorable(vwapYield, false), "VWAP yield reason");
  }

  /**
   * Creates a record built on none of the version 3 rules and without a final redemption date;
   * every flag is false.
   *
   * @throws IllegalArgumentException as the canonical constructor
   */
  public BondYieldRecord(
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
      YieldFigure vwapYield,
      @Nullable PriceBasis priceBasis,
      @Nullable PriceBasisSource priceBasisSource) {
    this(
        isin,
        tradeDate,
        exchangeName,
        calculationVersion,
        settlementDate,
        cleanPrice,
        accruedInterest,
        dirtyPrice,
        vwapPrice,
        streetYieldCompounding,
        xirr,
        streetYield,
        vwapYield,
        priceBasis,
        priceBasisSource,
        false,
        false,
        false,
        null,
        null,
        false);
  }

  /**
   * Returns this record with the three figures replaced and everything else unchanged.
   *
   * @param xirr the headline yield
   * @param streetYield the street yield
   * @param vwapYield the yield at the volume-weighted price
   * @return the new record
   * @throws IllegalArgumentException as the canonical constructor
   */
  BondYieldRecord withFigures(YieldFigure xirr, YieldFigure streetYield, YieldFigure vwapYield) {
    return new BondYieldRecord(
        isin,
        tradeDate,
        exchangeName,
        calculationVersion,
        settlementDate,
        cleanPrice,
        accruedInterest,
        dirtyPrice,
        vwapPrice,
        streetYieldCompounding,
        xirr,
        streetYield,
        vwapYield,
        priceBasis,
        priceBasisSource,
        partialAsFinal,
        scaledAmounts,
        lowRedemptionTotal,
        finalRedemptionDate,
        scheduleRepair,
        unitRedemption);
  }

  /**
   * Builds the record of a summary whose calculation failed: every figure is {@code
   * CALCULATION_ERROR}, nothing else is stored and every version 3 flag is false.
   *
   * @param prices the summary
   * @param settlementDate the settlement date of its trade
   * @param decision the bond's price basis decision, recorded on the record
   * @return the record, at the current calculation version
   */
  public static BondYieldRecord failed(
      YieldPrices prices, LocalDate settlementDate, PriceBasisDecision decision) {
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
        error,
        decision.basis(),
        decision.source());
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
