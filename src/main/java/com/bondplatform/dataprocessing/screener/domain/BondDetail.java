package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One bond's details page (LLD section 20.12, decision 0014): its screener row, the stored details
 * the list does not hold, and the trading and cash-flow tables, worked out for one copy.
 *
 * @param latestTradeDate the copy's anchor date
 * @param asOfDate the copy's as-of date
 * @param bond the bond's screener row
 * @param issueDate the allotment date as stored
 * @param securityCover the asset cover, or {@code null} when not stored
 * @param collateralAssets the recorded assets; empty for an unsecured bond
 * @param trading the trading table
 * @param cashFlows the future payments for the requested number of bonds
 * @param lastTradeAge the age of the row's last trade date on the as-of date (decision 0016), or
 *     {@code null} without one
 * @param thinlyTraded whether none of the bond traded over {@code 3M} (decision 0016)
 * @param outstandingFaceValue the bond's face value on the as-of date (decision 0016), or {@code
 *     null} when no rule of LLD section 20.12 gives one
 * @param purchase what buying the requested number of bonds costs and pays back (decision 0016)
 * @param yieldToMaturity the stored yield record of the last trade date, or its absence as {@link
 *     BondYield#notYetComputed()} (decision 0020); never {@code null}
 */
public record BondDetail(
    @Nullable LocalDate latestTradeDate,
    LocalDate asOfDate,
    ScreenerBond bond,
    @Nullable LocalDate issueDate,
    @Nullable SecurityCover securityCover,
    List<BondDetailFacts.CollateralAsset> collateralAssets,
    TradingSummary trading,
    CashFlowTable cashFlows,
    @Nullable DataAge lastTradeAge,
    boolean thinlyTraded,
    @Nullable OutstandingFaceValue outstandingFaceValue,
    PurchaseSums purchase,
    BondYield yieldToMaturity) {

  /** Keeps an unmodifiable copy of the assets. */
  public BondDetail {
    collateralAssets = List.copyOf(collateralAssets);
  }

  /**
   * The asset cover as stored.
   *
   * @param value the cover in percentage points
   * @param basis what the cover is measured on, or {@code null}
   */
  public record SecurityCover(BigDecimal value, @Nullable String basis) {}
}
