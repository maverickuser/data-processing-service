package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One screener row with its derived attributes (LLD sections 20.6 and 20.7), built by {@link
 * ScreenerRowBuilder}.
 *
 * @param isin the security
 * @param issuerName the issuer name as stored
 * @param bseScripCode the BSE scrip code of the latest summary, as stored
 * @param rating the lead rating, or {@code null} when the row is {@link RatingGrade#UNRATED}
 * @param ratings every agency's current rating, by agency preference then agency name
 * @param ratedBy the agency groups of the current ratings that have a notch; empty when unrated
 * @param couponRate the coupon rate in percentage points, as stored, or {@code null} when not known
 * @param incomePerLakhFaceValuePerYear the coupon times 1,000, exactly: the yearly income in rupees
 *     on ₹1,00,000 of face value; {@code null} without a coupon or for {@link
 *     Structure#PART_REPAYMENT}
 * @param interestFrequency how often the row pays interest
 * @param structure the repayment structure
 * @param redemptionDate the redemption date as stored, or {@code null} when not known
 * @param matured whether the redemption date is before the copy's as-of date
 * @param lastTrade the latest BSE summary, its fields as stored
 * @param tradedVolumes the traded-volume sums of every period
 * @param backing whether the row is backed by collateral
 * @param repaymentPriority the repayment priority
 * @param issuerType the issuer type
 * @param defaultOnRecord whether any agency's current rating has notch {@code D}
 * @param creditEnhanced whether any agency's current rating is marked {@code (CE)} or {@code (SO)}
 *     ({@link CreditEnhancement})
 * @param yieldToMaturity the stored XIRR of the latest summary or the reason it has none (decision
 *     0020); never {@code null}
 * @param bondName the bond name as stored and trimmed, or {@code null} when not known (decision
 *     0024)
 * @param bseShortName the latest BSE summary's short name, trimmed, or {@code null}
 * @param formerIssuerNames the former issuer names in order, trimmed, none blank
 * @param industry the finest industry level, trimmed, or {@code null} when not known
 * @param taxTreatment whether the bond is tax free
 * @param sharesListed whether the issuer's shares are listed
 * @param scheduleNote the note about its schedule, or {@code null}
 */
public record ScreenerBond(
    Isin isin,
    @Nullable String issuerName,
    @Nullable String bseScripCode,
    @Nullable ScreenerRating rating,
    List<ScreenerRating> ratings,
    Set<RatingAgencyGroup> ratedBy,
    @Nullable BigDecimal couponRate,
    @Nullable BigDecimal incomePerLakhFaceValuePerYear,
    InterestFrequency interestFrequency,
    Structure structure,
    @Nullable LocalDate redemptionDate,
    boolean matured,
    LastTrade lastTrade,
    TradedVolumes tradedVolumes,
    Backing backing,
    RepaymentPriority repaymentPriority,
    IssuerType issuerType,
    boolean defaultOnRecord,
    boolean creditEnhanced,
    YieldFigure yieldToMaturity,
    @Nullable String bondName,
    @Nullable String bseShortName,
    List<String> formerIssuerNames,
    @Nullable String industry,
    TaxTreatment taxTreatment,
    SharesListed sharesListed,
    @Nullable ScheduleNote scheduleNote,
    @Nullable String noYieldReason)
    implements BondSortKey {

  /**
   * Keeps unmodifiable copies of the collections.
   *
   * @throws IllegalArgumentException if the lead rating has no notch
   */
  public ScreenerBond {
    if ((noYieldReason == null) != (yieldToMaturity.reason() == null)) {
      throw new IllegalArgumentException("A no-yield sentence goes with a yield reason, only");
    }
    if (rating != null && rating.notch() == null) {
      throw new IllegalArgumentException("A lead rating must have a notch");
    }
    ratings = List.copyOf(ratings);
    formerIssuerNames = List.copyOf(formerIssuerNames);
    EnumSet<RatingAgencyGroup> groups = EnumSet.noneOf(RatingAgencyGroup.class);
    groups.addAll(ratedBy);
    ratedBy = Collections.unmodifiableSet(groups);
  }

  /** A bond worded with its yield reason's fallback sentence, or none when it has a yield. */
  public ScreenerBond(
      Isin isin,
      @Nullable String issuerName,
      @Nullable String bseScripCode,
      @Nullable ScreenerRating rating,
      List<ScreenerRating> ratings,
      Set<RatingAgencyGroup> ratedBy,
      @Nullable BigDecimal couponRate,
      @Nullable BigDecimal incomePerLakhFaceValuePerYear,
      InterestFrequency interestFrequency,
      Structure structure,
      @Nullable LocalDate redemptionDate,
      boolean matured,
      LastTrade lastTrade,
      TradedVolumes tradedVolumes,
      Backing backing,
      RepaymentPriority repaymentPriority,
      IssuerType issuerType,
      boolean defaultOnRecord,
      boolean creditEnhanced,
      YieldFigure yieldToMaturity,
      @Nullable String bondName,
      @Nullable String bseShortName,
      List<String> formerIssuerNames,
      @Nullable String industry,
      TaxTreatment taxTreatment,
      SharesListed sharesListed,
      @Nullable ScheduleNote scheduleNote) {
    this(
        isin,
        issuerName,
        bseScripCode,
        rating,
        ratings,
        ratedBy,
        couponRate,
        incomePerLakhFaceValuePerYear,
        interestFrequency,
        structure,
        redemptionDate,
        matured,
        lastTrade,
        tradedVolumes,
        backing,
        repaymentPriority,
        issuerType,
        defaultOnRecord,
        creditEnhanced,
        yieldToMaturity,
        bondName,
        bseShortName,
        formerIssuerNames,
        industry,
        taxTreatment,
        sharesListed,
        scheduleNote,
        yieldToMaturity.reason() == null ? null : NoYieldFallbacks.of(yieldToMaturity.reason()));
  }

  /**
   * Returns this bond with another headline yield and its sentence.
   *
   * @param figure the yield figure
   * @param sentence why there is none, or {@code null} when there is one
   * @return the bond
   */
  public ScreenerBond withYield(YieldFigure figure, @Nullable String sentence) {
    return new ScreenerBond(
        isin,
        issuerName,
        bseScripCode,
        rating,
        ratings,
        ratedBy,
        couponRate,
        incomePerLakhFaceValuePerYear,
        interestFrequency,
        structure,
        redemptionDate,
        matured,
        lastTrade,
        tradedVolumes,
        backing,
        repaymentPriority,
        issuerType,
        defaultOnRecord,
        creditEnhanced,
        figure,
        bondName,
        bseShortName,
        formerIssuerNames,
        industry,
        taxTreatment,
        sharesListed,
        scheduleNote,
        sentence);
  }

  /** Returns the lead rating's grade, or {@link RatingGrade#UNRATED} without a lead rating. */
  public RatingGrade grade() {
    return rating == null ? RatingGrade.UNRATED : rating.grade();
  }

  /** Returns this row with another schedule note. */
  public ScreenerBond withScheduleNote(@Nullable ScheduleNote note) {
    return new ScreenerBond(
        isin,
        issuerName,
        bseScripCode,
        rating,
        ratings,
        ratedBy,
        couponRate,
        incomePerLakhFaceValuePerYear,
        interestFrequency,
        structure,
        redemptionDate,
        matured,
        lastTrade,
        tradedVolumes,
        backing,
        repaymentPriority,
        issuerType,
        defaultOnRecord,
        creditEnhanced,
        yieldToMaturity,
        bondName,
        bseShortName,
        formerIssuerNames,
        industry,
        taxTreatment,
        sharesListed,
        note,
        noYieldReason);
  }

  /** Returns the lead rating's notch, or {@code null} when the row is unrated. */
  @Override
  public @Nullable Notch leadNotch() {
    return rating == null ? null : rating.notch();
  }

  /**
   * Returns the yield the yield sort reads: the stored XIRR when it is shown, and {@code null} for
   * every reason, an out-of-range value included.
   */
  @Override
  public @Nullable BigDecimal shownYield() {
    return yieldToMaturity.reason() == null ? yieldToMaturity.value() : null;
  }

  /** Returns the latest summary's close price, or {@code null} when not stored. */
  @Override
  public @Nullable BigDecimal closePrice() {
    return lastTrade.closePrice();
  }

  /** Returns the traded volume of one period, in bond units. */
  @Override
  public BigInteger tradedVolume(VolumePeriod period) {
    return tradedVolumes.forPeriod(period);
  }
}
