package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One bond's details page (LLD section 20.12, decision 0014): its screener row, the stored details
 * the list does not hold, and the trading and cash-flow tables, worked out for one copy. The bond's
 * names (decision 0024) are its row's {@link ScreenerBond#bondName()}, {@link
 * ScreenerBond#bseShortName()} and {@link ScreenerBond#formerIssuerNames()}: the details apply no
 * second rule to them.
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
 * @param issuer the issuer's CIN, listed shares, nature and industry (decision 0024)
 * @param issue the issue mode and subscription dates (decision 0024)
 * @param tax the tax treatment and income tax section (decision 0024)
 * @param guarantee the guarantee status and guarantors (decision 0024)
 * @param redemption the redemption type and option terms (decision 0024)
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
    BondYield yieldToMaturity,
    Issuer issuer,
    Issue issue,
    Tax tax,
    Guarantee guarantee,
    Redemption redemption) {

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

  /**
   * The four stored industry levels, coarsest first, as stored (decision 0022).
   *
   * @param macro the {@code industry_macro}
   * @param sector the {@code industry_sector}
   * @param industry the {@code industry}
   * @param basicIndustry the {@code industry_basic}, the finest level
   */
  public record IndustryLevels(
      @Nullable String macro,
      @Nullable String sector,
      @Nullable String industry,
      @Nullable String basicIndustry) {

    /** No level stored. */
    public static final IndustryLevels NONE = new IndustryLevels(null, null, null, null);
  }

  /**
   * The issuer (decision 0024).
   *
   * @param cin the {@code issuer_cin} as stored
   * @param sharesListed the row's listed shares, so the details and the list agree
   * @param nature the {@code issuer_nature} as stored
   * @param industry the four stored industry levels
   */
  public record Issuer(
      @Nullable String cin,
      SharesListed sharesListed,
      @Nullable String nature,
      IndustryLevels industry) {}

  /**
   * The issue, as stored (decision 0022).
   *
   * @param mode the {@code issue_mode}
   * @param scheduledOpeningDate the {@code subscription_opening_date}
   * @param scheduledClosingDate the {@code subscription_scheduled_closing_date}
   * @param actualClosingDate the {@code subscription_actual_closing_date}
   */
  public record Issue(
      @Nullable String mode,
      @Nullable LocalDate scheduledOpeningDate,
      @Nullable LocalDate scheduledClosingDate,
      @Nullable LocalDate actualClosingDate) {

    /** No issue field stored. */
    public static final Issue NONE = new Issue(null, null, null, null);
  }

  /**
   * The tax treatment (decision 0024).
   *
   * @param taxFree {@code true} for {@link TaxTreatment#TAX_FREE}, {@code false} for {@link
   *     TaxTreatment#TAXABLE}, {@code null} when not known
   * @param incomeTaxSection the {@code income_tax_section} as stored
   */
  public record Tax(@Nullable Boolean taxFree, @Nullable String incomeTaxSection) {

    /**
     * Returns the tax of a row's treatment and the stored section.
     *
     * @param treatment the row's tax treatment
     * @param incomeTaxSection the stored section
     * @return the tax, whose {@code taxFree} follows the treatment
     */
    public static Tax of(TaxTreatment treatment, @Nullable String incomeTaxSection) {
      Boolean taxFree =
          switch (treatment) {
            case TAX_FREE -> Boolean.TRUE;
            case TAXABLE -> Boolean.FALSE;
            case NOT_KNOWN -> null;
          };
      return new Tax(taxFree, incomeTaxSection);
    }
  }

  /**
   * The guarantee (decision 0024).
   *
   * @param status the {@code guarantee_status} as stored
   * @param guarantors one per stored guarantee, in recording order, each withheld by {@link
   *     Guarantor#of}
   */
  public record Guarantee(@Nullable String status, List<Guarantor> guarantors) {

    /** Keeps an unmodifiable copy of the guarantors. */
    public Guarantee {
      guarantors = List.copyOf(guarantors);
    }
  }

  /**
   * The redemption (decision 0024).
   *
   * @param type the {@code redemption_type} as stored
   * @param defaulted the {@code defaulted_redemption} as stored
   * @param callOption the call option's terms, or {@code null} when it is not on record
   * @param putOption the put option's terms, or {@code null} when it is not on record
   */
  public record Redemption(
      @Nullable String type,
      @Nullable String defaulted,
      @Nullable OptionTerms callOption,
      @Nullable OptionTerms putOption) {}
}
