package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The stored bond page fields of decision 0022 that one bond's details read beyond its screener row
 * (LLD sections 15.3 and 20.12, decision 0024), values as stored. The guarantees are read apart, as
 * {@link Guarantor}s, so no withheld guarantor value is ever held here.
 *
 * @param issuerCin the {@code issuer_cin}
 * @param issuerNature the {@code issuer_nature}
 * @param industry the four stored industry levels
 * @param issue the issue mode and the three subscription dates
 * @param incomeTaxSection the {@code income_tax_section}
 * @param guaranteeStatus the {@code guarantee_status}
 * @param redemptionType the {@code redemption_type}
 * @param defaultedRedemption the {@code defaulted_redemption}
 * @param callOption the four stored call option texts
 * @param putOption the four stored put option texts
 */
public record BondPageFacts(
    @Nullable String issuerCin,
    @Nullable String issuerNature,
    BondDetail.IndustryLevels industry,
    BondDetail.Issue issue,
    @Nullable String incomeTaxSection,
    @Nullable String guaranteeStatus,
    @Nullable String redemptionType,
    @Nullable String defaultedRedemption,
    StoredOption callOption,
    StoredOption putOption) {

  /** The fields of a security that has none of them stored, or is no longer stored. */
  public static final BondPageFacts NONE =
      new BondPageFacts(
          null,
          null,
          BondDetail.IndustryLevels.NONE,
          BondDetail.Issue.NONE,
          null,
          null,
          null,
          null,
          StoredOption.NONE,
          StoredOption.NONE);

  /**
   * The four stored texts of a call or put option, as stored.
   *
   * @param dates the {@code *_option_dates} text
   * @param deadline the {@code *_option_deadline} text
   * @param notice the {@code *_option_notice} text
   * @param priceBasis the {@code *_option_price_basis} text
   */
  public record StoredOption(
      @Nullable String dates,
      @Nullable String deadline,
      @Nullable String notice,
      @Nullable String priceBasis) {

    /** An option without any stored text. */
    public static final StoredOption NONE = new StoredOption(null, null, null, null);

    /**
     * Returns the option's terms on an as-of date.
     *
     * @param asOfDate the as-of date of the screener copy
     * @return the terms by {@link OptionTerms#of}, or {@code null} when the option is not on record
     */
    public @Nullable OptionTerms terms(LocalDate asOfDate) {
      return OptionTerms.of(dates, deadline, notice, priceBasis, asOfDate);
    }
  }
}
