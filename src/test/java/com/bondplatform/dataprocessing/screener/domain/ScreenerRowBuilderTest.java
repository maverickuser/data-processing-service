package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Test case U-SCR-13: lead rating, rated-by set, ratings order and default on record (LLD section
 * 20.6), table-driven over the section's multi-agency examples and each rule.
 */
class ScreenerRowBuilderTest {

  private static final String CRISIL = "CRISIL Ratings Limited";
  private static final String ICRA = "ICRA Limited";
  private static final String CARE = "CARE Ratings Limited";
  private static final String INDIA_RATINGS = "INDIA RATING AND RESEARCH PVT. LTD";
  private static final String BRICKWORK = "Brickwork Ratings India Pvt. Ltd.";
  private static final String ACUITE = "ACUITE Ratings & Research Limited";
  private static final LocalDate EARLY = LocalDate.parse("2025-01-10");
  private static final LocalDate LATE = LocalDate.parse("2025-06-01");
  private static final Instant RECORDED = Instant.parse("2026-01-05T10:00:00Z");
  private static final Instant RECORDED_LATER = Instant.parse("2026-02-05T10:00:00Z");
  private static final LocalDate AS_OF = LocalDate.parse("2026-11-28");

  private final ScreenerRowBuilder builder = new ScreenerRowBuilder(NoYieldFallbacks::explain);

  static Stream<Arguments> multiAgencyCases() {
    return Stream.of(
        row(
            "CRISIL AA+ and ICRA A: preferred agency",
            List.of(rating(ICRA, "ICRA A"), rating(CRISIL, "CRISIL AA+")),
            CRISIL,
            "AA+",
            RatingGrade.AA,
            Set.of(RatingAgencyGroup.CRISIL, RatingAgencyGroup.ICRA),
            false),
        row(
            "ICRA D and CRISIL AAA: lead AAA, default on record",
            List.of(rating(ICRA, "ICRA D"), rating(CRISIL, "CRISIL AAA")),
            CRISIL,
            "AAA",
            RatingGrade.AAA,
            Set.of(RatingAgencyGroup.CRISIL, RatingAgencyGroup.ICRA),
            true),
        row(
            "CRISIL suspended and ICRA A+: unnotched agency skipped",
            List.of(rating(CRISIL, "CRISIL AA (Suspended)"), rating(ICRA, "ICRA A+")),
            ICRA,
            "A+",
            RatingGrade.A,
            Set.of(RatingAgencyGroup.ICRA),
            false),
        row(
            "CARE A and India Ratings AA: CARE preferred",
            List.of(rating(INDIA_RATINGS, "IND AA"), rating(CARE, "CARE A")),
            CARE,
            "A",
            RatingGrade.A,
            Set.of(RatingAgencyGroup.CARE, RatingAgencyGroup.INDIA_RATINGS),
            false),
        row(
            "India Ratings before OTHER",
            List.of(rating(BRICKWORK, "BWR AAA"), rating(INDIA_RATINGS, "IND BBB")),
            INDIA_RATINGS,
            "BBB",
            RatingGrade.BBB,
            Set.of(RatingAgencyGroup.INDIA_RATINGS, RatingAgencyGroup.OTHER),
            false),
        row(
            "BWR BBB early and ACUITE BBB+ late: later date in OTHER",
            List.of(
                rating(BRICKWORK, "BWR BBB", EARLY, RECORDED_LATER),
                rating(ACUITE, "ACUITE BBB+", LATE, RECORDED)),
            ACUITE,
            "BBB+",
            RatingGrade.BBB,
            Set.of(RatingAgencyGroup.OTHER),
            false),
        row(
            "a dated rating beats an undated one",
            List.of(
                rating(ACUITE, "ACUITE AAA", null, RECORDED_LATER),
                rating(BRICKWORK, "BWR BB", EARLY, RECORDED)),
            BRICKWORK,
            "BB",
            RatingGrade.BELOW_BBB,
            Set.of(RatingAgencyGroup.OTHER),
            false),
        row(
            "same date: later recording time",
            List.of(
                rating(ACUITE, "ACUITE A", LATE, RECORDED),
                rating(BRICKWORK, "BWR A-", LATE, RECORDED_LATER)),
            BRICKWORK,
            "A-",
            RatingGrade.A,
            Set.of(RatingAgencyGroup.OTHER),
            false),
        row(
            "same date and recording time: agency name ascending",
            List.of(
                rating(BRICKWORK, "BWR AA", LATE, RECORDED),
                rating(ACUITE, "ACUITE A", LATE, RECORDED)),
            ACUITE,
            "A",
            RatingGrade.A,
            Set.of(RatingAgencyGroup.OTHER),
            false),
        row(
            "same date and recording time: a missing name last",
            List.of(
                rating(null, "AAA", LATE, RECORDED), rating(ACUITE, "ACUITE C", LATE, RECORDED)),
            ACUITE,
            "C",
            RatingGrade.BELOW_BBB,
            Set.of(RatingAgencyGroup.OTHER),
            false),
        row(
            "two names in one group: later date wins over name",
            List.of(
                rating("CRISIL Limited", "CRISIL A", EARLY, RECORDED),
                rating(CRISIL, "CRISIL AA", LATE, RECORDED)),
            CRISIL,
            "AA",
            RatingGrade.AA,
            Set.of(RatingAgencyGroup.CRISIL),
            false),
        row(
            "lead D is a recorded default",
            List.of(
                rating(CARE, "CARE D"), rating(INDIA_RATINGS, "IND D (ISSUER NOT COOPERATING)")),
            CARE,
            "D",
            RatingGrade.DEFAULT,
            Set.of(RatingAgencyGroup.CARE, RatingAgencyGroup.INDIA_RATINGS),
            true),
        row(
            "a withdrawn D is not a recorded default",
            List.of(rating(CRISIL, "CRISIL D (Withdrawn)"), rating(ICRA, "ICRA AA")),
            ICRA,
            "AA",
            RatingGrade.AA,
            Set.of(RatingAgencyGroup.ICRA),
            false),
        // The load passes only each agency's current rating (I-SCR-06 shows an earlier D is not
        // loaded), so this case documents the builder's input contract rather than a rule.
        row(
            "input contract: only current ratings are passed, so an earlier D never arrives",
            List.of(rating(ICRA, "ICRA BBB-")),
            ICRA,
            "BBB-",
            RatingGrade.BBB,
            Set.of(RatingAgencyGroup.ICRA),
            false),
        row(
            "only unnotched ratings: unrated",
            List.of(
                rating(ICRA, "WITHDRAWN"),
                rating(CRISIL, "CRISIL AA (Suspended)"),
                rating(CARE, "CARE A1+"),
                rating(BRICKWORK, " "),
                rating(ACUITE, null)),
            null,
            null,
            RatingGrade.UNRATED,
            Set.of(),
            false),
        row("no rating: unrated", List.of(), null, null, RatingGrade.UNRATED, Set.of(), false));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("multiAgencyCases")
  void choosesLeadRatingRatedBySetAndDefaultOnRecord(
      String description,
      List<CurrentRatingRow> currentRatings,
      @Nullable String leadAgencyName,
      @Nullable String leadNotch,
      RatingGrade grade,
      Set<RatingAgencyGroup> ratedBy,
      boolean defaultOnRecord) {
    ScreenerBond bond = builder.build(security(), currentRatings, AS_OF);

    Optional<ScreenerRating> lead = Optional.ofNullable(bond.rating());
    assertThat(lead.map(ScreenerRating::agencyName)).isEqualTo(Optional.ofNullable(leadAgencyName));
    assertThat(lead.map(ScreenerRating::notch).map(Notch::label))
        .isEqualTo(Optional.ofNullable(leadNotch));
    assertThat(lead.isPresent()).isEqualTo(leadNotch != null);
    assertThat(bond.grade()).isEqualTo(grade);
    assertThat(bond.ratedBy()).containsExactlyInAnyOrderElementsOf(ratedBy);
    assertThat(bond.defaultOnRecord()).isEqualTo(defaultOnRecord);
    assertThat(bond.ratings()).hasSameSizeAs(currentRatings);
  }

  /** U-SCR-17, decision 0013: any current rating marked (CE) or (SO), notched or not. */
  @Test
  void marksBondCreditEnhancedWhenAnyCurrentRatingCarriesTheMark() {
    ScreenerBond enhanced =
        builder.build(
            security(), List.of(rating(CRISIL, "CRISIL AA"), rating(CARE, "CARE A (CE)")), AS_OF);
    ScreenerBond plain = builder.build(security(), List.of(rating(CRISIL, "CRISIL AA")), AS_OF);
    ScreenerBond unrated = builder.build(security(), List.of(), AS_OF);

    assertThat(enhanced.creditEnhanced()).isTrue();
    assertThat(plain.creditEnhanced()).isFalse();
    assertThat(unrated.creditEnhanced()).isFalse();
  }

  @Test
  void ordersRatingsByAgencyPreferenceThenNameWithMissingNameLast() {
    List<CurrentRatingRow> currentRatings =
        List.of(
            rating(null, "AA"),
            rating(INDIA_RATINGS, "IND A"),
            rating(BRICKWORK, "BWR BBB"),
            rating(CARE, "CARE A1+"),
            rating(ACUITE, "ACUITE BB"),
            rating(ICRA, "WITHDRAWN"),
            rating(CRISIL, "CRISIL AAA"));

    ScreenerBond bond = builder.build(security(), currentRatings, AS_OF);

    assertThat(bond.ratings())
        .extracting(ScreenerRating::agencyName)
        .containsExactly(CRISIL, ICRA, CARE, INDIA_RATINGS, ACUITE, BRICKWORK, null);
    assertThat(bond.ratings())
        .extracting(ScreenerRating::agency)
        .containsExactly(
            RatingAgencyGroup.CRISIL,
            RatingAgencyGroup.ICRA,
            RatingAgencyGroup.CARE,
            RatingAgencyGroup.INDIA_RATINGS,
            RatingAgencyGroup.OTHER,
            RatingAgencyGroup.OTHER,
            RatingAgencyGroup.OTHER);
    assertThat(bond.ratings().get(1).notch()).isNull();
    assertThat(bond.ratings().get(1).grade()).isEqualTo(RatingGrade.UNRATED);
  }

  @Test
  void carriesTheSecurityLatestTradeAndVolumesAsLoaded() {
    ScreenerSecurityRow security = security();

    ScreenerBond bond = builder.build(security, List.of(rating(CRISIL, "CRISIL AAA")), AS_OF);

    assertThat(bond.isin()).isEqualTo(security.isin());
    assertThat(bond.issuerName()).isEqualTo("ADITYA BIRLA HOUSING FINANCE LIMITED");
    assertThat(bond.bseScripCode()).isEqualTo("976009");
    assertThat(bond.lastTrade()).isEqualTo(security.lastTrade());
    assertThat(bond.lastTrade().closePrice()).isEqualTo(new BigDecimal("114200.00"));
    assertThat(bond.tradedVolumes()).isEqualTo(security.tradedVolumes());
    assertThat(bond.tradedVolume(VolumePeriod.ONE_MONTH)).isEqualTo(BigInteger.valueOf(3));
  }

  @Test
  void keepsNullLatestTradeFieldsAndUnknownScalars() {
    LastTrade emptyTrade = new LastTrade(LocalDate.parse("2026-11-27"), null, null, null);
    ScreenerSecurityRow security =
        new ScreenerSecurityRow(
            Isin.of("INE000A01010"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            emptyTrade,
            volumes(),
            InterestSchedule.NONE,
            null,
            false,
            null,
            null,
            List.of(),
            null,
            null,
            null,
            null);

    ScreenerBond bond = builder.build(security, List.of(), AS_OF);

    assertThat(bond.issuerName()).isNull();
    assertThat(bond.bseScripCode()).isNull();
    assertThat(bond.lastTrade()).isEqualTo(emptyTrade);
    assertThat(bond.ratings()).isEmpty();
    assertThat(bond.couponRate()).isNull();
    assertThat(bond.incomePerLakhFaceValuePerYear()).isNull();
    assertThat(bond.interestFrequency()).isEqualTo(InterestFrequency.OTHER);
    assertThat(bond.structure()).isEqualTo(Structure.NOT_KNOWN);
    assertThat(bond.redemptionDate()).isNull();
    assertThat(bond.matured()).isFalse();
    assertThat(bond.backing()).isEqualTo(Backing.NOT_KNOWN);
    assertThat(bond.repaymentPriority()).isEqualTo(RepaymentPriority.NOT_KNOWN);
    assertThat(bond.issuerType()).isEqualTo(IssuerType.NOT_KNOWN);
  }

  /** Test case U-SCR-29: a stored XIRR is the row's yield as stored, with scale 12 kept. */
  @Test
  void carriesTheStoredXirrOfTheLatestSummary() {
    ScreenerBond bond =
        builder.build(
            withYield(YieldFigure.shown(new BigDecimal("0.076949999999"))), List.of(), AS_OF);

    assertThat(bond.yieldToMaturity().value()).isEqualTo(new BigDecimal("0.076949999999"));
    assertThat(bond.shownYield()).hasScaleOf(12);
    assertThat(bond.yieldToMaturity().reason()).isNull();
    assertThat(bond.shownYield()).isEqualTo(new BigDecimal("0.076949999999"));
  }

  /** Test case U-SCR-29: every stored reason, {@code CALCULATION_ERROR} included, is kept. */
  @ParameterizedTest
  @EnumSource(
      value = YieldReason.class,
      names = {"NOT_YET_COMPUTED"},
      mode = EnumSource.Mode.EXCLUDE)
  void carriesStoredReasonWithNoValueAndNeverZeroYield(YieldReason reason) {
    ScreenerBond bond = builder.build(withYield(YieldFigure.absent(reason)), List.of(), AS_OF);

    assertThat(bond.yieldToMaturity()).isEqualTo(YieldFigure.absent(reason));
    assertThat(bond.shownYield()).isNull();
  }

  /** Test case U-SCR-29: an out-of-range value stays in the row but is never a shown yield. */
  @Test
  void keepsAnOutOfRangeValueButDoesNotShowIt() {
    ScreenerBond bond =
        builder.build(
            withYield(YieldFigure.outOfRange(new BigDecimal("0.600000000000"))), List.of(), AS_OF);

    assertThat(bond.yieldToMaturity().reason()).isEqualTo(YieldReason.OUT_OF_RANGE);
    assertThat(bond.yieldToMaturity().value()).isEqualTo(new BigDecimal("0.600000000000"));
    assertThat(bond.shownYield()).isNull();
  }

  /** Test case U-SCR-29: a summary with no record yet gives {@code NOT_YET_COMPUTED}. */
  @Test
  void givesNotYetComputedWhenTheLatestSummaryHasNoRecord() {
    ScreenerBond bond = builder.build(withYield(null), List.of(), AS_OF);

    assertThat(bond.yieldToMaturity()).isEqualTo(YieldFigure.absent(YieldReason.NOT_YET_COMPUTED));
    assertThat(bond.shownYield()).isNull();
  }

  /** Test case U-SCR-32: names and industry are kept as stored but trimmed, blank as unknown. */
  @Test
  void carriesTheNamesAndIndustryTrimmedAndFormerNamesInOrderWithoutNulls() {
    ScreenerBond bond =
        builder.build(
            withNames(
                "  9.25% NCD Series IV ",
                "ABHFL26 ",
                List.of(" Old One", "   ", "Old Three"),
                "\u2003Housing Finance Company "),
            List.of(),
            AS_OF);

    assertThat(bond.bondName()).isEqualTo("9.25% NCD Series IV");
    assertThat(bond.bseShortName()).isEqualTo("ABHFL26");
    assertThat(bond.formerIssuerNames()).containsExactly("Old One", "Old Three");
    assertThat(bond.industry()).isEqualTo("Housing Finance Company");
  }

  @Test
  void leavesBlankOrMissingNamesAndIndustryNull() {
    ScreenerBond blank = builder.build(withNames(" ", "\t", List.of(), "\u2003"), List.of(), AS_OF);
    ScreenerBond missing = builder.build(withNames(null, null, List.of(), null), List.of(), AS_OF);

    for (ScreenerBond bond : List.of(blank, missing)) {
      assertThat(bond.bondName()).isNull();
      assertThat(bond.bseShortName()).isNull();
      assertThat(bond.formerIssuerNames()).isEmpty();
      assertThat(bond.industry()).isNull();
    }
  }

  /** Test case U-SCR-36: the row keeps the derived values, not the stored texts. */
  @Test
  void derivesTaxTreatmentAndListedSharesFromTheStoredTexts() {
    ScreenerSecurityRow base = security();
    ScreenerBond listedFree = builder.build(withTexts(base, " yes ", "L12345"), List.of(), AS_OF);
    ScreenerBond unlistedTaxable = builder.build(withTexts(base, "No", "u999"), List.of(), AS_OF);
    ScreenerBond unknown = builder.build(withTexts(base, "Maybe", "F111"), List.of(), AS_OF);
    ScreenerBond none = builder.build(withTexts(base, null, null), List.of(), AS_OF);

    assertThat(listedFree.taxTreatment()).isEqualTo(TaxTreatment.TAX_FREE);
    assertThat(listedFree.sharesListed()).isEqualTo(SharesListed.LISTED);
    assertThat(unlistedTaxable.taxTreatment()).isEqualTo(TaxTreatment.TAXABLE);
    assertThat(unlistedTaxable.sharesListed()).isEqualTo(SharesListed.NOT_LISTED);
    assertThat(unknown.taxTreatment()).isEqualTo(TaxTreatment.NOT_KNOWN);
    assertThat(unknown.sharesListed()).isEqualTo(SharesListed.NOT_KNOWN);
    assertThat(none.taxTreatment()).isEqualTo(TaxTreatment.NOT_KNOWN);
    assertThat(none.sharesListed()).isEqualTo(SharesListed.NOT_KNOWN);
  }

  private static ScreenerSecurityRow withNames(
      @Nullable String bondName,
      @Nullable String shortName,
      List<String> formerNames,
      @Nullable String industry) {
    ScreenerSecurityRow base = security();
    return new ScreenerSecurityRow(
        base.isin(),
        base.issuerName(),
        base.bseScripCode(),
        base.couponRate(),
        base.redemptionDate(),
        base.issuerOwnershipType(),
        base.collateralStatus(),
        base.seniorityRepayment(),
        base.lastTrade(),
        base.tradedVolumes(),
        base.interestSchedule(),
        base.yieldToMaturity(),
        base.hasPartialRedemption(),
        bondName,
        shortName,
        formerNames,
        industry,
        base.taxFree(),
        base.issuerCin(),
        null);
  }

  private static ScreenerSecurityRow withTexts(
      ScreenerSecurityRow base, @Nullable String taxFree, @Nullable String issuerCin) {
    return new ScreenerSecurityRow(
        base.isin(),
        base.issuerName(),
        base.bseScripCode(),
        base.couponRate(),
        base.redemptionDate(),
        base.issuerOwnershipType(),
        base.collateralStatus(),
        base.seniorityRepayment(),
        base.lastTrade(),
        base.tradedVolumes(),
        base.interestSchedule(),
        base.yieldToMaturity(),
        base.hasPartialRedemption(),
        base.bondName(),
        base.bseShortName(),
        base.formerIssuerNames(),
        base.industry(),
        taxFree,
        issuerCin,
        null);
  }

  private static ScreenerSecurityRow withYield(@Nullable YieldFigure figure) {
    ScreenerSecurityRow base = security();
    return new ScreenerSecurityRow(
        base.isin(),
        base.issuerName(),
        base.bseScripCode(),
        base.couponRate(),
        base.redemptionDate(),
        base.issuerOwnershipType(),
        base.collateralStatus(),
        base.seniorityRepayment(),
        base.lastTrade(),
        base.tradedVolumes(),
        base.interestSchedule(),
        figure,
        base.hasPartialRedemption(),
        null,
        null,
        List.of(),
        null,
        null,
        null,
        null);
  }

  private static Arguments row(
      String description,
      List<CurrentRatingRow> currentRatings,
      @Nullable String leadAgencyName,
      @Nullable String leadNotch,
      RatingGrade grade,
      Set<RatingAgencyGroup> ratedBy,
      boolean defaultOnRecord) {
    return Arguments.of(
        description, currentRatings, leadAgencyName, leadNotch, grade, ratedBy, defaultOnRecord);
  }

  private static CurrentRatingRow rating(@Nullable String agencyName, @Nullable String text) {
    return rating(agencyName, text, EARLY, RECORDED);
  }

  private static CurrentRatingRow rating(
      @Nullable String agencyName,
      @Nullable String text,
      @Nullable LocalDate ratingDate,
      Instant firstRecordedAt) {
    return new CurrentRatingRow(agencyName, text, ratingDate, "Stable", firstRecordedAt);
  }

  /** Returns the yearly-paying security of the LLD 20.7 response example. */
  static ScreenerSecurityRow security() {
    return new ScreenerSecurityRow(
        Isin.of("INE831R08076"),
        "ADITYA BIRLA HOUSING FINANCE LIMITED",
        "976009",
        new BigDecimal("8.94"),
        LocalDate.parse("2029-06-08"),
        "Non PSU",
        "Unsecured",
        "Subordinate Tier 1",
        new LastTrade(
            LocalDate.parse("2026-11-27"),
            new BigDecimal("114200.00"),
            new BigDecimal("100000.00"),
            BigInteger.valueOf(14)),
        volumes(),
        new InterestSchedule(
            2,
            dates("2026-06-08", "2027-06-08", "2028-06-08", "2029-06-08"),
            dates("2025-06-09", "2026-06-08", "2027-06-08", "2028-06-08", "2029-06-08")),
        null,
        false,
        null,
        null,
        List.of(),
        null,
        null,
        null,
        null);
  }

  /** Returns ISO dates as a list, in the order given. */
  static List<LocalDate> dates(String... isoDates) {
    return Stream.of(isoDates).map(LocalDate::parse).toList();
  }

  /** Returns sums that grow by one with each longer period: 1 for 1D, 3 for 1M, 14 for 12M. */
  static TradedVolumes volumes() {
    Map<VolumePeriod, BigInteger> sums = new EnumMap<>(VolumePeriod.class);
    BigInteger sum = BigInteger.ZERO;
    for (VolumePeriod period : VolumePeriod.values()) {
      sum = sum.add(BigInteger.ONE);
      sums.put(period, sum);
    }
    return new TradedVolumes(sums);
  }

  /** U-SCR-70: a row has a sentence exactly when its yield has a reason. */
  @Test
  void rowHasTheFallbackSentenceExactlyWithoutYield() {
    ScreenerBond bond =
        new ScreenerRowBuilder(NoYieldFallbacks::explain).build(security(), List.of(), AS_OF);

    assertThat(bond.noYieldReason()).isEqualTo(NoYieldFallbacks.of(YieldReason.NOT_YET_COMPUTED));
    assertThat(bond.withYield(YieldFigure.shown(BigDecimal.ONE), null).noYieldReason()).isNull();
    assertThatThrownBy(() -> bond.withYield(YieldFigure.shown(BigDecimal.ONE), "x"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
