package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Builds a screener row from its loaded raw values by the rules of LLD section 20.6. Pure: it reads
 * nothing but its arguments and keeps no state, so one instance may build every row of a copy.
 */
public final class ScreenerRowBuilder {

  /** Rupees of yearly income on ₹1,00,000 of face value per percentage point of coupon. */
  private static final BigDecimal INCOME_PER_LAKH_PER_PERCENT = new BigDecimal("1000");

  private final NoYieldExplainer explainer;

  /**
   * Creates a builder.
   *
   * @param explainer words why a bond has no yield
   */
  public ScreenerRowBuilder(NoYieldExplainer explainer) {
    this.explainer = explainer;
  }

  /**
   * Builds one row.
   *
   * <p>The ratings list holds every current rating in {@link CurrentRatingOrder#forListing()}
   * order. The lead rating is the first rating with a notch in {@link CurrentRatingOrder#forLead()}
   * order, so ratings without a notch are skipped; with none the row is unrated. The rated-by set
   * holds the agency groups of the ratings with a notch, and the row is a recorded default when any
   * current rating has notch {@code D}, whatever the lead rating is. It is credit enhanced when any
   * current rating, with or without a notch, is marked {@code (CE)} or {@code (SO)}.
   *
   * <p>The row's yield is the stored figure of its latest summary, as stored, or {@link
   * YieldReason#NOT_YET_COMPUTED} when that summary has no record yet (decision 0020).
   *
   * <p>The row is {@linkplain Maturity#isMatured matured} when its redemption date is before the
   * as-of date; without a redemption date it never is. The interest frequency is {@link
   * InterestSchedule#frequency}, the structure {@link Structure#of}, and the issuer type, backing
   * and repayment priority come from their stored values. The income per ₹1 lakh face value a year
   * is the coupon times 1,000, exactly, and {@code null} without a coupon or for {@link
   * Structure#PART_REPAYMENT}. Since decision 0024 the bond name, BSE short name, former issuer
   * names and industry are kept trimmed (blank is {@code null}), and the tax treatment and listed
   * shares are derived from the stored {@code tax_free} text and CIN.
   *
   * @param security the security's loaded scalar values, latest trade, volumes and cash-flow inputs
   * @param currentRatings each agency's current rating of the security, in any order
   * @param asOfDate the copy's as-of date, the "today" of every date rule
   * @return the row
   */
  public ScreenerBond build(
      ScreenerSecurityRow security, List<CurrentRatingRow> currentRatings, LocalDate asOfDate) {
    List<ScreenerRating> ratings =
        currentRatings.stream()
            .sorted(CurrentRatingOrder.forListing())
            .map(CurrentRatingRow::toScreenerRating)
            .toList();
    LocalDate redemptionDate = security.redemptionDate();
    boolean matured = Maturity.isMatured(redemptionDate, asOfDate);
    Structure structure = Structure.of(security.couponRate(), security.hasPartialRedemption());
    YieldFigure stored = security.yieldToMaturity();
    ScheduleRepair repair = security.scheduleRepair();
    YieldFigure figure = stored == null ? YieldFigure.absent(YieldReason.NOT_YET_COMPUTED) : stored;
    return new ScreenerBond(
        security.isin(),
        security.issuerName(),
        security.bseScripCode(),
        leadRating(currentRatings),
        ratings,
        ratedBy(ratings),
        security.couponRate(),
        incomePerLakhFaceValuePerYear(security.couponRate(), structure),
        security.interestSchedule().frequency(redemptionDate, asOfDate),
        structure,
        redemptionDate,
        matured,
        security.lastTrade(),
        security.tradedVolumes(),
        Backing.forCollateralStatus(security.collateralStatus()),
        RepaymentPriority.forSeniorityRepayment(security.seniorityRepayment()),
        IssuerType.forOwnershipType(security.issuerOwnershipType()),
        ratings.stream().anyMatch(rating -> rating.notch() == Notch.D),
        CreditEnhancement.anyMarked(ratings),
        figure,
        trimmed(security.bondName()),
        trimmed(security.bseShortName()),
        security.formerIssuerNames().stream()
            .map(ScreenerRowBuilder::trimmed)
            .filter(Objects::nonNull)
            .toList(),
        trimmed(security.industry()),
        TaxTreatment.ofTaxFree(security.taxFree()),
        SharesListed.ofCin(security.issuerCin()),
        repair == null ? null : ScheduleNote.of(repair, asOfDate),
        noYieldReason(figure.reason(), security.noYieldFacts()));
  }

  /** The explainer's sentence, the fallback without facts, or {@code null} with a yield. */
  private @Nullable String noYieldReason(
      @Nullable YieldReason reason, @Nullable NoYieldFacts facts) {
    if (reason == null) {
      return null;
    }
    return facts == null ? NoYieldFallbacks.of(reason) : explainer.explain(facts);
  }

  /** Returns a stored text trimmed, or {@code null} when it is {@code null} or blank. */
  private static @Nullable String trimmed(@Nullable String text) {
    if (text == null) {
      return null;
    }
    String value = text.strip();
    return value.isEmpty() ? null : value;
  }

  private static @Nullable BigDecimal incomePerLakhFaceValuePerYear(
      @Nullable BigDecimal couponRate, Structure structure) {
    if (couponRate == null || structure == Structure.PART_REPAYMENT) {
      return null;
    }
    return couponRate.multiply(INCOME_PER_LAKH_PER_PERCENT);
  }

  private static @Nullable ScreenerRating leadRating(List<CurrentRatingRow> currentRatings) {
    return currentRatings.stream()
        .sorted(CurrentRatingOrder.forLead())
        .map(CurrentRatingRow::toScreenerRating)
        .filter(rating -> rating.notch() != null)
        .findFirst()
        .orElse(null);
  }

  private static Set<RatingAgencyGroup> ratedBy(List<ScreenerRating> ratings) {
    Set<RatingAgencyGroup> groups = EnumSet.noneOf(RatingAgencyGroup.class);
    ratings.stream()
        .filter(rating -> rating.notch() != null)
        .forEach(rating -> groups.add(rating.agency()));
    return groups;
  }
}
