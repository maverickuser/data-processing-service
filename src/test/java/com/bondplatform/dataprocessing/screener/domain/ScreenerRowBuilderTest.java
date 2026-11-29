package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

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

  private final ScreenerRowBuilder builder = new ScreenerRowBuilder();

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
        // An agency's earlier D is not its current rating, so the load never passes it here.
        row(
            "only the current rating counts, not an earlier D",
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
    ScreenerBond bond = builder.build(security(), currentRatings);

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

    ScreenerBond bond = builder.build(security(), currentRatings);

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

    ScreenerBond bond = builder.build(security, List.of(rating(CRISIL, "CRISIL AAA")));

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
        new ScreenerSecurityRow(Isin.of("INE000A01010"), null, null, emptyTrade, volumes());

    ScreenerBond bond = builder.build(security, List.of());

    assertThat(bond.issuerName()).isNull();
    assertThat(bond.bseScripCode()).isNull();
    assertThat(bond.lastTrade()).isEqualTo(emptyTrade);
    assertThat(bond.ratings()).isEmpty();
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

  private static ScreenerSecurityRow security() {
    return new ScreenerSecurityRow(
        Isin.of("INE831R08076"),
        "ADITYA BIRLA HOUSING FINANCE LIMITED",
        "976009",
        new LastTrade(
            LocalDate.parse("2026-11-27"),
            new BigDecimal("114200.00"),
            new BigDecimal("100000.00"),
            BigInteger.valueOf(14)),
        volumes());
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
}
