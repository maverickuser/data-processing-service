package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One universe security as loaded for the screener copy (LLD section 20.9, first and third load
 * statements): its stored scalar values, its latest BSE summary, its traded-volume sums, and what
 * its cash flows say about interest dates and partial redemptions.
 *
 * @param isin the security
 * @param issuerName the issuer name as stored
 * @param bseScripCode the {@code security_code} of the latest BSE summary, as stored
 * @param couponRate the {@code coupon_rate_value} in percentage points, from either source, as
 *     stored
 * @param redemptionDate the {@code redemption_date} as stored
 * @param issuerOwnershipType the {@code issuer_ownership_type} as stored
 * @param collateralStatus the {@code collateral_status} as stored
 * @param seniorityRepayment the {@code seniority_repayment} as stored
 * @param lastTrade the latest BSE summary
 * @param tradedVolumes the traded-volume sums of every period
 * @param interestSchedule the interest dates the frequency rule reads
 * @param yieldToMaturity the stored yield figure of the latest summary, or {@code null} when no
 *     record is stored for it yet
 * @param hasPartialRedemption whether a cash flow's {@code event_type}, trimmed and uppercased, is
 *     {@code PARTIAL REDEMPTION}
 * @param bondName the {@code security_name} as stored (decision 0024)
 * @param bseShortName the {@code security_short_name} of the latest BSE summary, as stored
 * @param formerIssuerNames the {@code former_issuer_name_1} to {@code _3} that are set, in that
 *     order, as stored
 * @param industry the finest industry level ({@code industry_basic}) as stored
 * @param taxFree the {@code tax_free} text as stored
 * @param issuerCin the {@code issuer_cin} as stored
 * @param scheduleRepair the stored schedule repair of the latest summary, or {@code null}
 */
public record ScreenerSecurityRow(
    Isin isin,
    @Nullable String issuerName,
    @Nullable String bseScripCode,
    @Nullable BigDecimal couponRate,
    @Nullable LocalDate redemptionDate,
    @Nullable String issuerOwnershipType,
    @Nullable String collateralStatus,
    @Nullable String seniorityRepayment,
    LastTrade lastTrade,
    TradedVolumes tradedVolumes,
    InterestSchedule interestSchedule,
    @Nullable YieldFigure yieldToMaturity,
    boolean hasPartialRedemption,
    @Nullable String bondName,
    @Nullable String bseShortName,
    List<String> formerIssuerNames,
    @Nullable String industry,
    @Nullable String taxFree,
    @Nullable String issuerCin,
    @Nullable ScheduleRepair scheduleRepair,
    @Nullable NoYieldFacts noYieldFacts) {

  /** A row without the facts of the no-yield rules: a missing yield gets its fallback sentence. */
  public ScreenerSecurityRow(
      Isin isin,
      @Nullable String issuerName,
      @Nullable String bseScripCode,
      @Nullable BigDecimal couponRate,
      @Nullable LocalDate redemptionDate,
      @Nullable String issuerOwnershipType,
      @Nullable String collateralStatus,
      @Nullable String seniorityRepayment,
      LastTrade lastTrade,
      TradedVolumes tradedVolumes,
      InterestSchedule interestSchedule,
      @Nullable YieldFigure yieldToMaturity,
      boolean hasPartialRedemption,
      @Nullable String bondName,
      @Nullable String bseShortName,
      List<String> formerIssuerNames,
      @Nullable String industry,
      @Nullable String taxFree,
      @Nullable String issuerCin,
      @Nullable ScheduleRepair scheduleRepair) {
    this(
        isin,
        issuerName,
        bseScripCode,
        couponRate,
        redemptionDate,
        issuerOwnershipType,
        collateralStatus,
        seniorityRepayment,
        lastTrade,
        tradedVolumes,
        interestSchedule,
        yieldToMaturity,
        hasPartialRedemption,
        bondName,
        bseShortName,
        formerIssuerNames,
        industry,
        taxFree,
        issuerCin,
        scheduleRepair,
        null);
  }

  /**
   * Returns this row with the facts of the no-yield rules.
   *
   * @param facts the facts
   * @return the row
   */
  public ScreenerSecurityRow withNoYieldFacts(NoYieldFacts facts) {
    return new ScreenerSecurityRow(
        isin,
        issuerName,
        bseScripCode,
        couponRate,
        redemptionDate,
        issuerOwnershipType,
        collateralStatus,
        seniorityRepayment,
        lastTrade,
        tradedVolumes,
        interestSchedule,
        yieldToMaturity,
        hasPartialRedemption,
        bondName,
        bseShortName,
        formerIssuerNames,
        industry,
        taxFree,
        issuerCin,
        scheduleRepair,
        facts);
  }
}
