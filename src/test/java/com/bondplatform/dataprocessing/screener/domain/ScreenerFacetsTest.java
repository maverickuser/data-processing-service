package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.CouponBin;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.IndustryCount;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.IssuerCount;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.MaturityBin;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFacets.ValueCount;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Test case U-SCR-16 and acceptance AC-4 and AC-9: facets computed over a fixed copy's rows (LLD
 * section 20.8). Totals apply every filter; each chip group, the issuers and each histogram apply
 * every filter except their own.
 */
class ScreenerFacetsTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  private static final List<String> AGENCIES =
      List.of("CRISIL", "CARE", "India Ratings", "Brickwork");

  private static final List<String> RATING_TEXTS =
      List.of("CRISIL AAA", "CRISIL AA", "[ICRA]A", "CARE BBB", "IND BB+", "CARE D", "WITHDRAWN");

  @Test
  void totalsCountMatchingRowsTopThreeGradesAndDistinctNamedIssuers() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").issuer("X").rated("CRISIL", "CRISIL AAA").build(),
            bond("INE000000002").issuer("X").rated("ICRA", "[ICRA]AA-").build(),
            bond("INE000000003").issuer("Y").rated("CARE", "CARE A+").build(),
            bond("INE000000004").issuer("Z").rated("CARE", "CARE BBB+").build(),
            bond("INE000000005").issuer(null).rated("CARE", "CARE D").build(),
            bond("INE000000006").issuer(null).build(),
            bond("INE000000007").issuer("M").redeems(AS_OF.minusDays(1), AS_OF).build());

    ScreenerFacets facets = ScreenerFacets.of(rows, ScreenerFilters.NONE, AS_OF, null);

    assertThat(facets.totals()).isEqualTo(new ScreenerFacets.Totals(6, 3, 3));
  }

  @Test
  void everyChipGroupListsEveryValueInWireOrderWithZeros() {
    ScreenerFacets facets = ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, null);

    assertThat(values(facets.ratingGrade())).containsExactly(RatingGrade.values());
    assertThat(values(facets.ratingAgency()))
        .containsExactly(
            RatingAgencyGroup.CRISIL,
            RatingAgencyGroup.ICRA,
            RatingAgencyGroup.INDIA_RATINGS,
            RatingAgencyGroup.CARE,
            RatingAgencyGroup.OTHER);
    assertThat(values(facets.issuerType())).containsExactly(IssuerType.values());
    assertThat(values(facets.security())).containsExactly(Backing.values());
    assertThat(values(facets.seniority())).containsExactly(RepaymentPriority.values());
    assertThat(values(facets.interestFrequency())).containsExactly(InterestFrequency.values());
    assertThat(values(facets.structure())).containsExactly(Structure.values());
    Stream.of(
            facets.ratingGrade(),
            facets.ratingAgency(),
            facets.issuerType(),
            facets.security(),
            facets.seniority(),
            facets.interestFrequency(),
            facets.structure())
        .flatMap(List::stream)
        .forEach(chip -> assertThat(chip.count()).isZero());
    assertThat(facets.totals()).isEqualTo(new ScreenerFacets.Totals(0, 0, 0));
    assertThat(facets.issuers()).isEmpty();
    assertThat(facets.couponHistogram().bins()).hasSize(32).allMatch(bin -> bin.count() == 0);
    assertThat(facets.maturityHistogram().bins()).hasSize(20).allMatch(bin -> bin.count() == 0);
  }

  @Test
  void chipGroupLeavesOutItsOwnFilterButAppliesTheOthers() {
    ScreenerBond aaaSecured =
        bond("INE000000001").rated("CRISIL", "CRISIL AAA").backing(Backing.SECURED).build();
    ScreenerBond aaSecured =
        bond("INE000000002").rated("CRISIL", "CRISIL AA").backing(Backing.SECURED).build();
    ScreenerBond aaUnsecured =
        bond("INE000000003").rated("CRISIL", "CRISIL AA").backing(Backing.UNSECURED).build();
    ScreenerFilters filters =
        filters(
            b -> {
              b.grades = Set.of(RatingGrade.AAA);
              b.backings = Set.of(Backing.SECURED);
            });

    ScreenerFacets facets =
        ScreenerFacets.of(List.of(aaaSecured, aaSecured, aaUnsecured), filters, AS_OF, null);

    assertThat(count(facets.ratingGrade(), RatingGrade.AAA)).isEqualTo(1);
    assertThat(count(facets.ratingGrade(), RatingGrade.AA)).isEqualTo(1);
    assertThat(count(facets.security(), Backing.SECURED)).isEqualTo(1);
    assertThat(count(facets.security(), Backing.UNSECURED)).isZero();
    assertThat(count(facets.issuerType(), IssuerType.NOT_KNOWN)).isEqualTo(1);
    assertThat(facets.totals().matching()).isEqualTo(1);
  }

  @Test
  void rowsWithoutDecision0024ValuesLeaveTheNewPartsEmptyAndTheOldPartsAsTheyWere() {
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < 7; i++) {
      rows.add(bond("INE00000010" + i).issuer("X" + i % 3).rated("CRISIL", "CRISIL AA").build());
    }

    ScreenerFacets facets = ScreenerFacets.of(rows, ScreenerFilters.NONE, AS_OF, null);

    assertThat(facets.totals()).isEqualTo(new ScreenerFacets.Totals(7, 7, 3));
    assertThat(facets.industries()).isEmpty();
    assertThat(facets.industryNotKnownCount()).isEqualTo(7);
    assertThat(values(facets.taxTreatment())).containsExactly(TaxTreatment.values());
    assertThat(values(facets.sharesListed())).containsExactly(SharesListed.values());
    assertThat(count(facets.taxTreatment(), TaxTreatment.NOT_KNOWN)).isEqualTo(7);
    assertThat(count(facets.sharesListed(), SharesListed.NOT_KNOWN)).isEqualTo(7);
    assertThat(count(facets.taxTreatment(), TaxTreatment.TAX_FREE)).isZero();
  }

  @Test
  void industriesKeepTheTopFortyByCountThenNameAndCountRowsWithoutOne() {
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = 0; i < 45; i++) {
      String name = String.format("Ind%02d", i);
      int copies = i >= 40 ? 3 : 1;
      for (int copy = 0; copy < copies; copy++) {
        rows.add(bond(String.format("INE0%02d%05d", i, copy)).industry(name).build());
      }
    }
    rows.add(bond("INE999999991").build());
    rows.add(bond("INE999999992").industry("Zulu").build());

    ScreenerFacets facets = ScreenerFacets.of(rows, ScreenerFilters.NONE, AS_OF, null);

    assertThat(facets.industries()).hasSize(40);
    assertThat(facets.industries().subList(0, 6))
        .containsExactly(
            new IndustryCount("Ind40", 3),
            new IndustryCount("Ind41", 3),
            new IndustryCount("Ind42", 3),
            new IndustryCount("Ind43", 3),
            new IndustryCount("Ind44", 3),
            new IndustryCount("Ind00", 1));
    assertThat(facets.industries().getLast()).isEqualTo(new IndustryCount("Ind34", 1));
    assertThat(facets.industryNotKnownCount()).isEqualTo(1);
  }

  @Test
  void selectedIndustriesAreAddedWithTheirCountsAndTheGroupLeavesItselfOut() {
    ScreenerBond banking = bond("INE000000201").industry("Banking").issuer("A").build();
    ScreenerBond finance = bond("INE000000202").industry("Finance").issuer("A").build();
    ScreenerBond unknown = bond("INE000000203").issuer("B").build();
    ScreenerBond otherIssuer = bond("INE000000204").industry("Finance").issuer("C").build();
    ScreenerFilters filters =
        filters(
            b -> {
              b.industries = Set.of("Banking", "Not In The Copy");
              b.issuers = Set.of("A");
            });

    ScreenerFacets facets =
        ScreenerFacets.of(List.of(banking, finance, unknown, otherIssuer), filters, AS_OF, null);

    assertThat(facets.industries())
        .containsExactly(
            new IndustryCount("Banking", 1),
            new IndustryCount("Finance", 1),
            new IndustryCount("Not In The Copy", 0));
    assertThat(facets.industryNotKnownCount()).isZero();
    assertThat(facets.totals().matching()).isEqualTo(1);
    assertThat(facets.issuers()).containsExactly(new IssuerCount("A", 1));
  }

  @Test
  void industryNotKnownSelectionKeepsTheNotKnownCountOverTheOtherFilters() {
    ScreenerBond known = bond("INE000000211").industry("Banking").build();
    ScreenerBond unknownCare = bond("INE000000212").rated("CARE", "CARE A").build();
    ScreenerBond unknownCrisil = bond("INE000000213").rated("CRISIL", "CRISIL AAA").build();
    ScreenerFilters filters =
        filters(
            b -> {
              b.industryNotKnown = true;
              b.grades = Set.of(RatingGrade.A);
            });

    ScreenerFacets facets =
        ScreenerFacets.of(List.of(known, unknownCare, unknownCrisil), filters, AS_OF, null);

    assertThat(facets.industryNotKnownCount()).isEqualTo(1);
    assertThat(facets.industries()).isEmpty();
    assertThat(facets.totals().matching()).isEqualTo(1);
  }

  @Test
  void taxTreatmentAndSharesListedChipsCountOverEveryFilterExceptTheirOwn() {
    ScreenerBond freeListed =
        bond("INE000000221").tax(TaxTreatment.TAX_FREE).listed(SharesListed.LISTED).build();
    ScreenerBond taxableListed =
        bond("INE000000222").tax(TaxTreatment.TAXABLE).listed(SharesListed.LISTED).build();
    ScreenerBond taxableUnlisted =
        bond("INE000000223").tax(TaxTreatment.TAXABLE).listed(SharesListed.NOT_LISTED).build();
    ScreenerFilters filters =
        filters(
            b -> {
              b.taxTreatments = Set.of(TaxTreatment.TAXABLE);
              b.sharesListed = Set.of(SharesListed.LISTED);
            });

    ScreenerFacets facets =
        ScreenerFacets.of(
            List.of(freeListed, taxableListed, taxableUnlisted), filters, AS_OF, null);

    assertThat(count(facets.taxTreatment(), TaxTreatment.TAX_FREE)).isEqualTo(1);
    assertThat(count(facets.taxTreatment(), TaxTreatment.TAXABLE)).isEqualTo(1);
    assertThat(count(facets.taxTreatment(), TaxTreatment.NOT_KNOWN)).isZero();
    assertThat(count(facets.sharesListed(), SharesListed.LISTED)).isEqualTo(1);
    assertThat(count(facets.sharesListed(), SharesListed.NOT_LISTED)).isEqualTo(1);
    assertThat(facets.totals().matching()).isEqualTo(1);
  }

  @Test
  void rowFailingTwoLeftOutGroupsCountsInNoFacet() {
    ScreenerBond failsGradeAndCoupon =
        bond("INE000000001").issuer("X").rated("CARE", "CARE BBB").coupon("1").build();
    ScreenerFilters filters =
        filters(
            b -> {
              b.grades = Set.of(RatingGrade.AAA);
              b.coupon = new CouponRange(new BigDecimal("5"), new BigDecimal("16"));
            });

    ScreenerFacets facets = ScreenerFacets.of(List.of(failsGradeAndCoupon), filters, AS_OF, null);

    assertThat(count(facets.ratingGrade(), RatingGrade.BBB)).isZero();
    assertThat(facets.couponHistogram().bins().get(2).count()).isZero();
    assertThat(facets.issuers()).isEmpty();
    assertThat(facets.totals().matching()).isZero();
  }

  @Test
  void ratingAgencyCountsEachRowUnderEveryAgencyThatRatesItAndLeavesOutItsFilter() {
    ScreenerBond crisilAndIcra =
        bond("INE000000001").rated("CRISIL", "CRISIL AA").rated("ICRA", "[ICRA]A").build();
    ScreenerBond care = bond("INE000000002").rated("CARE", "CARE A").build();
    ScreenerBond withdrawnOnly = bond("INE000000003").rated("ICRA", "WITHDRAWN").build();
    ScreenerFilters filters = filters(b -> b.agencies = Set.of(RatingAgencyGroup.CARE));

    ScreenerFacets facets =
        ScreenerFacets.of(List.of(crisilAndIcra, care, withdrawnOnly), filters, AS_OF, null);

    assertThat(facets.ratingAgency())
        .containsExactly(
            new ValueCount<>(RatingAgencyGroup.CRISIL, 1),
            new ValueCount<>(RatingAgencyGroup.ICRA, 1),
            new ValueCount<>(RatingAgencyGroup.INDIA_RATINGS, 0),
            new ValueCount<>(RatingAgencyGroup.CARE, 1),
            new ValueCount<>(RatingAgencyGroup.OTHER, 0));
    assertThat(facets.totals().matching()).isEqualTo(1);
  }

  @Test
  void filtersNoFacetLeavesOutApplyToEveryFacet() {
    ScreenerBond kept = bond("INE000000001").issuer("Kept Ltd").coupon("7").build();
    ScreenerBond defaulted =
        bond("INE000000002").issuer("Kept Ltd").rated("ICRA", "[ICRA]D").coupon("7").build();
    ScreenerBond otherName = bond("INE000000003").issuer("Other Ltd").coupon("7").build();
    ScreenerBond matured =
        bond("INE000000004")
            .issuer("Kept Ltd")
            .coupon("7")
            .redeems(AS_OF.minusDays(1), AS_OF)
            .build();
    ScreenerFilters filters =
        filters(
            b -> {
              b.query = "kept";
              b.hideDefaults = true;
            });

    ScreenerFacets facets =
        ScreenerFacets.of(List.of(kept, defaulted, otherName, matured), filters, AS_OF, null);

    assertThat(count(facets.ratingGrade(), RatingGrade.UNRATED)).isEqualTo(1);
    assertThat(count(facets.ratingGrade(), RatingGrade.DEFAULT)).isZero();
    assertThat(facets.issuers()).containsExactly(new IssuerCount("Kept Ltd", 1));
    assertThat(facets.couponHistogram().bins().get(14).count()).isEqualTo(1);
    assertThat(facets.maturityHistogram().maturedCount()).isZero();
    assertThat(facets.maturityHistogram().unknownCount()).isEqualTo(1);
  }

  @Test
  void issuersKeepTheTopFortyByCountThenNameInCodePointOrder() {
    List<ScreenerBond> rows = new ArrayList<>();
    int serial = 0;
    for (int issuer = 0; issuer < 45; issuer++) {
      int bonds = issuer < 5 ? 3 : 1;
      for (int bond = 0; bond < bonds; bond++) {
        rows.add(bond(isin(serial++)).issuer(String.format("I%02d", 44 - issuer)).build());
      }
    }
    rows.add(bond(isin(serial++)).issuer("a lower-case name").build());
    rows.add(bond(isin(serial)).issuer(null).build());

    List<IssuerCount> issuers =
        ScreenerFacets.of(rows, ScreenerFilters.NONE, AS_OF, null).issuers();

    assertThat(issuers).hasSize(40);
    assertThat(issuers.subList(0, 6))
        .containsExactly(
            new IssuerCount("I40", 3),
            new IssuerCount("I41", 3),
            new IssuerCount("I42", 3),
            new IssuerCount("I43", 3),
            new IssuerCount("I44", 3),
            new IssuerCount("I00", 1));
    assertThat(issuers.getLast()).isEqualTo(new IssuerCount("I34", 1));
  }

  @Test
  void issuerSearchIgnoresCaseAndSelectedIssuersAreAddedWithTheirCountsZeroIncluded() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").issuer("Alpha Housing Finance").build(),
            bond("INE000000002").issuer("Alpha Housing Finance").build(),
            bond("INE000000003").issuer("BETA HOUSING").build(),
            bond("INE000000004").issuer("Gamma Power").build(),
            bond("INE000000005").issuer("Delta Power").build());
    ScreenerFilters filters = filters(b -> b.issuers = Set.of("Gamma Power", "Not In The Copy"));

    ScreenerFacets facets = ScreenerFacets.of(rows, filters, AS_OF, "hOuSiNg");

    assertThat(facets.issuers())
        .containsExactly(
            new IssuerCount("Alpha Housing Finance", 2),
            new IssuerCount("BETA HOUSING", 1),
            new IssuerCount("Gamma Power", 1),
            new IssuerCount("Not In The Copy", 0));
    assertThat(facets.totals().matching()).isEqualTo(1);
    assertThat(ScreenerFacets.of(rows, filters, AS_OF, "Power").issuers())
        .containsExactly(
            new IssuerCount("Delta Power", 1),
            new IssuerCount("Gamma Power", 1),
            new IssuerCount("Not In The Copy", 0));
  }

  @Test
  void selectedIssuersMissingFromTheFortyFollowThemByCountThenName() {
    List<ScreenerBond> rows = new ArrayList<>();
    int serial = 0;
    for (int issuer = 0; issuer < 40; issuer++) {
      for (int bond = 0; bond < 3; bond++) {
        rows.add(bond(isin(serial++)).issuer(String.format("T%02d", issuer)).build());
      }
    }
    for (String name : List.of("Zulu", "Zulu", "Bravo", "Alpha", "Charlie")) {
      rows.add(bond(isin(serial++)).issuer(name).build());
    }
    ScreenerFilters filters =
        filters(
            b ->
                b.issuers =
                    Set.of("Absent B", "Charlie", "Absent A", "Bravo", "Zulu", "Alpha", "T05"));

    List<IssuerCount> issuers = ScreenerFacets.of(rows, filters, AS_OF, null).issuers();

    assertThat(issuers).hasSize(46);
    assertThat(issuers.subList(0, 40)).allMatch(issuer -> issuer.count() == 3);
    assertThat(issuers.subList(40, 46))
        .containsExactly(
            new IssuerCount("Zulu", 2),
            new IssuerCount("Alpha", 1),
            new IssuerCount("Bravo", 1),
            new IssuerCount("Charlie", 1),
            new IssuerCount("Absent A", 0),
            new IssuerCount("Absent B", 0));
  }

  @Test
  void selectedIssuerAlreadyListedIsNotRepeated() {
    List<ScreenerBond> rows = List.of(bond("INE000000001").issuer("Alpha").build());

    assertThat(
            ScreenerFacets.of(rows, filters(b -> b.issuers = Set.of("Alpha")), AS_OF, null)
                .issuers())
        .containsExactly(new IssuerCount("Alpha", 1));
  }

  @Test
  void refusesAnIssuerSearchOverTheCap() {
    assertThatThrownBy(
            () -> ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, "x".repeat(65)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, "x".repeat(64)).issuers())
        .isEmpty();
  }

  @Test
  void couponHistogramHasThirtyTwoHalfPointBinsOpenFromFifteenPointFive() {
    List<CouponBin> bins =
        ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, null).couponHistogram().bins();

    assertThat(bins.getFirst().from()).isEqualByComparingTo("0");
    assertThat(bins.getFirst().to()).isEqualByComparingTo("0.5");
    assertThat(bins.get(30).from()).isEqualByComparingTo("15");
    assertThat(bins.get(30).to()).isEqualByComparingTo("15.5");
    assertThat(bins.getLast().from()).isEqualByComparingTo("15.5");
    assertThat(bins.getLast().to()).isNull();
  }

  @ParameterizedTest
  @CsvSource({
    "0, 0",
    "0.00, 0",
    "0.4999, 0",
    "0.5, 1",
    "0.50, 1",
    "8.94, 17",
    "15.4999, 30",
    "15.5, 31",
    "16, 31",
    "99.75, 31"
  })
  void couponHistogramPutsEachCouponInTheBinOfItsHalfPoint(String coupon, int bin) {
    ScreenerFacets facets =
        ScreenerFacets.of(
            List.of(bond("INE000000001").coupon(coupon).build()),
            ScreenerFilters.NONE,
            AS_OF,
            null);

    assertThat(binCounts(facets.couponHistogram().bins(), CouponBin::count))
        .containsExactlyEntriesOf(Map.of(bin, 1));
    assertThat(facets.couponHistogram().unknownCount()).isZero();
  }

  @Test
  void couponHistogramLeavesOutTheCouponRangeAndCountsUnknownCoupons() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").coupon("3").build(),
            bond("INE000000002").coupon("9").build(),
            bond("INE000000003").coupon(null).build(),
            bond("INE000000004").coupon("9").structure(Structure.REGULAR).build());
    ScreenerFilters filters =
        filters(
            b -> {
              b.coupon = new CouponRange(new BigDecimal("8"), new BigDecimal("10"));
              b.structures = Set.of(Structure.NOT_KNOWN);
            });

    ScreenerFacets facets = ScreenerFacets.of(rows, filters, AS_OF, null);

    assertThat(binCounts(facets.couponHistogram().bins(), CouponBin::count))
        .containsExactlyInAnyOrderEntriesOf(Map.of(6, 1, 18, 1));
    assertThat(facets.couponHistogram().unknownCount()).isEqualTo(1);
    assertThat(facets.totals().matching()).isEqualTo(1);
  }

  @Test
  void maturityHistogramHasTwentySixMonthBinsOpenFromOneHundredFourteen() {
    List<MaturityBin> bins =
        ScreenerFacets.of(List.of(), ScreenerFilters.NONE, AS_OF, null).maturityHistogram().bins();

    assertThat(bins.getFirst()).isEqualTo(new MaturityBin(0, 6, 0));
    assertThat(bins.get(18)).isEqualTo(new MaturityBin(108, 114, 0));
    assertThat(bins.getLast()).isEqualTo(new MaturityBin(114, null, 0));
  }

  @ParameterizedTest
  @CsvSource({
    "2026-11-30, 2026-11-30, 0",
    "2026-11-30, 2027-05-29, 0",
    "2026-11-30, 2027-05-30, 1",
    "2026-11-30, 2036-05-29, 18",
    "2026-11-30, 2036-05-30, 19",
    "2026-11-30, 2066-01-01, 19",
    "2026-08-31, 2027-02-27, 0",
    "2026-08-31, 2027-02-28, 1",
    "2027-08-31, 2028-02-29, 1"
  })
  void maturityHistogramBinsByWholeCalendarMonthsFromTheAsOfDate(
      LocalDate asOf, LocalDate redemption, int bin) {
    ScreenerFacets facets =
        ScreenerFacets.of(
            List.of(bond("INE000000001").redeems(redemption, asOf).build()),
            ScreenerFilters.NONE,
            asOf,
            null);

    assertThat(binCounts(facets.maturityHistogram().bins(), MaturityBin::count))
        .containsExactlyEntriesOf(Map.of(bin, 1));
  }

  @Test
  void maturityHistogramLeavesOutTheMaturityRangeAndCountsUnknownAndMaturedRows() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").redeems(AS_OF.plusMonths(2), AS_OF).build(),
            bond("INE000000002").redeems(AS_OF.plusYears(4), AS_OF).build(),
            bond("INE000000003").redeems(null, AS_OF).build(),
            bond("INE000000004").redeems(AS_OF.minusDays(1), AS_OF).build(),
            bond("INE000000005").redeems(AS_OF.minusYears(1), AS_OF).build());
    ScreenerFilters filters =
        filters(
            b -> {
              b.maturity = new MaturityRange(new BigDecimal("3"), new BigDecimal("5"));
              b.includeMatured = true;
            });

    ScreenerFacets facets = ScreenerFacets.of(rows, filters, AS_OF, null);

    assertThat(binCounts(facets.maturityHistogram().bins(), MaturityBin::count))
        .containsExactlyInAnyOrderEntriesOf(Map.of(0, 1, 8, 1));
    assertThat(facets.maturityHistogram().unknownCount()).isEqualTo(1);
    assertThat(facets.maturityHistogram().maturedCount()).isEqualTo(2);
    assertThat(facets.totals().matching()).isEqualTo(1);
    assertThat(
            ScreenerFacets.of(rows, ScreenerFilters.NONE, AS_OF, null)
                .maturityHistogram()
                .maturedCount())
        .isZero();
  }

  /**
   * AC-4: each chip's count is the number of rows the list would hold with that chip as its group's
   * only selection, and each histogram and the issuers agree with the matcher with their own filter
   * cleared, for varied rows and filters.
   */
  @ParameterizedTest
  @MethodSource("filterSets")
  void everyCountAgreesWithTheListMatcherWithItsOwnGroupReplaced(
      Consumer<ScreenerFiltersTest.Builder> base) {
    List<ScreenerBond> rows = variedRows(400);
    ScreenerFacets facets = ScreenerFacets.of(rows, build(base, b -> {}), AS_OF, "issuer");

    assertThat(facets.totals().matching()).isEqualTo(matchCount(rows, base, b -> {}));
    for (RatingGrade grade : RatingGrade.values()) {
      assertThat(count(facets.ratingGrade(), grade))
          .isEqualTo(matchCount(rows, base, b -> b.grades = Set.of(grade)));
    }
    for (RatingAgencyGroup agency : RatingAgencyGroup.values()) {
      assertThat(count(facets.ratingAgency(), agency))
          .isEqualTo(matchCount(rows, base, b -> b.agencies = Set.of(agency)));
    }
    for (IssuerType type : IssuerType.values()) {
      assertThat(count(facets.issuerType(), type))
          .isEqualTo(matchCount(rows, base, b -> b.issuerTypes = Set.of(type)));
    }
    for (Backing backing : Backing.values()) {
      assertThat(count(facets.security(), backing))
          .isEqualTo(matchCount(rows, base, b -> b.backings = Set.of(backing)));
    }
    for (RepaymentPriority priority : RepaymentPriority.values()) {
      assertThat(count(facets.seniority(), priority))
          .isEqualTo(matchCount(rows, base, b -> b.priorities = Set.of(priority)));
    }
    for (InterestFrequency frequency : InterestFrequency.values()) {
      assertThat(count(facets.interestFrequency(), frequency))
          .isEqualTo(matchCount(rows, base, b -> b.frequencies = Set.of(frequency)));
    }
    for (Structure structure : Structure.values()) {
      assertThat(count(facets.structure(), structure))
          .isEqualTo(matchCount(rows, base, b -> b.structures = Set.of(structure)));
    }
    List<ScreenerBond> couponRows = matches(rows, base, b -> b.coupon = CouponRange.WHOLE);
    int[] couponBins = new int[32];
    for (ScreenerBond row : couponRows) {
      if (row.couponRate() != null) {
        couponBins[Math.min(31, row.couponRate().multiply(BigDecimal.TWO).intValue())]++;
      }
    }
    assertThat(facets.couponHistogram().bins().stream().mapToInt(CouponBin::count).toArray())
        .containsExactly(couponBins);
    List<ScreenerBond> maturityRows = matches(rows, base, b -> b.maturity = MaturityRange.WHOLE);
    int[] maturityBins = new int[20];
    for (ScreenerBond row : maturityRows) {
      if (row.redemptionDate() != null && !row.matured()) {
        maturityBins[Math.min(19, wholeMonths(row.redemptionDate()) / 6)]++;
      }
    }
    assertThat(facets.maturityHistogram().bins().stream().mapToInt(MaturityBin::count).toArray())
        .containsExactly(maturityBins);
    Map<String, Integer> issuerCounts = new HashMap<>();
    for (ScreenerBond row : matches(rows, base, b -> b.issuers = Set.of())) {
      if (row.issuerName() != null) {
        issuerCounts.merge(row.issuerName(), 1, Integer::sum);
      }
    }
    for (IssuerCount issuer : facets.issuers()) {
      assertThat(issuer.count()).isEqualTo(issuerCounts.getOrDefault(issuer.name(), 0));
    }
  }

  /** NFR: one pass over the design's 10,000 rows stays cheap. */
  @Test
  void countsTenThousandRowsInOnePassWellWithinTheLatencyTarget() {
    List<ScreenerBond> rows = variedRows(10_000);
    ScreenerFilters filters =
        filters(
            b -> {
              b.grades = Set.of(RatingGrade.AA, RatingGrade.AAA);
              b.coupon = new CouponRange(new BigDecimal("2"), new BigDecimal("12"));
              b.includeMatured = true;
            });

    ScreenerFacets facets =
        assertTimeout(
            Duration.ofSeconds(1), () -> ScreenerFacets.of(rows, filters, AS_OF, "issuer 1"));

    assertThat(facets.totals().matching()).isPositive();
  }

  static Stream<Arguments> filterSets() {
    Consumer<ScreenerFiltersTest.Builder> none = b -> {};
    Consumer<ScreenerFiltersTest.Builder> mixed =
        b -> {
          b.grades = Set.of(RatingGrade.AA, RatingGrade.AAA, RatingGrade.UNRATED);
          b.agencies = Set.of(RatingAgencyGroup.CRISIL, RatingAgencyGroup.CARE);
          b.issuerTypes = Set.of(IssuerType.NON_PSU, IssuerType.NOT_KNOWN);
          b.coupon = new CouponRange(new BigDecimal("2"), new BigDecimal("12"));
          b.maturity = new MaturityRange(new BigDecimal("1"), new BigDecimal("8"));
          b.includeMatured = true;
          b.structures = Set.of(Structure.REGULAR, Structure.NOT_KNOWN);
          b.issuers = Set.of("Issuer 3", "ISSUER 5", "Absent");
        };
    Consumer<ScreenerFiltersTest.Builder> narrow =
        b -> {
          b.query = "issuer 1";
          b.hideDefaults = true;
          b.backings = Set.of(Backing.SECURED);
          b.priorities = Set.of(RepaymentPriority.SENIOR, RepaymentPriority.NOT_KNOWN);
          b.frequencies = Set.of(InterestFrequency.MONTHLY, InterestFrequency.YEARLY);
          b.coupon = new CouponRange(new BigDecimal("5.25"), new BigDecimal("16"));
          b.maturity = new MaturityRange(BigDecimal.ZERO, new BigDecimal("2.5"));
        };
    return Stream.of(Arguments.of(none), Arguments.of(mixed), Arguments.of(narrow));
  }

  private static List<ScreenerBond> variedRows(int size) {
    List<ScreenerBond> rows = new ArrayList<>(size);
    for (int i = 0; i < size; i++) {
      ScreenerBondFixture row =
          bond(isin(i))
              .issuer(i % 7 == 0 ? null : (i % 2 == 0 ? "Issuer " : "ISSUER ") + (i % 11))
              .coupon(i % 9 == 0 ? null : quarter(i * 37 % 81))
              .frequency(cycle(InterestFrequency.values(), i))
              .structure(cycle(Structure.values(), i % 5))
              .backing(cycle(Backing.values(), i % 4))
              .priority(cycle(RepaymentPriority.values(), i % 5))
              .issuerType(cycle(IssuerType.values(), i))
              .redeems(
                  i % 13 == 0
                      ? null
                      : AS_OF.withDayOfMonth(1).plusMonths(i * 7L % 150 - 12).plusDays(i % 31),
                  AS_OF);
      row.rated(AGENCIES.get(i % AGENCIES.size()), RATING_TEXTS.get(i % RATING_TEXTS.size()));
      if (i % 3 == 0) {
        row.rated("ICRA", "[ICRA]" + RATING_TEXTS.get((i / 3) % RATING_TEXTS.size()));
      }
      rows.add(row.build());
    }
    return rows;
  }

  /** Returns the value at {@code index} modulo the number of values. */
  private static <T> T cycle(T[] values, int index) {
    return values[index % values.length];
  }

  /** Returns {@code quarters / 4} as plain text: 0, 0.25, 0.5 and so on. */
  private static String quarter(int quarters) {
    return new BigDecimal(quarters).divide(new BigDecimal("4")).toPlainString();
  }

  private static int wholeMonths(LocalDate redemption) {
    int months = 0;
    while (!AS_OF.plusMonths(months + 1L).isAfter(redemption)) {
      months++;
    }
    return months;
  }

  private static int matchCount(
      Collection<ScreenerBond> rows,
      Consumer<ScreenerFiltersTest.Builder> base,
      Consumer<ScreenerFiltersTest.Builder> override) {
    return matches(rows, base, override).size();
  }

  /**
   * U-SCR-16, decision 0013: 17 price bins on a 1–2–5 scale from 0, the last open from ₹1 crore,
   * edges inclusive below; unknown prices counted apart; the price range left out of its own
   * histogram only.
   */
  @Test
  void priceHistogramBinsCloseOnTheLogScaleAndIgnoresOnlyThePriceRange() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").price("99.99").build(),
            bond("INE000000002").price("100").build(),
            bond("INE000000003").price("1000.00").build(),
            bond("INE000000004").price("101250.5").build(),
            bond("INE000000005").price("10000000").build(),
            bond("INE000000006").price("250000000").build(),
            bond("INE000000007").price(null).build(),
            bond("INE000000008").price("1000").rated("CARE", "CARE AAA").build());

    ScreenerFacets priced =
        ScreenerFacets.of(
            rows,
            filters(
                b -> {
                  b.price = new PriceRange(new BigDecimal("1000"), new BigDecimal("1000"));
                  b.grades = Set.of(RatingGrade.UNRATED);
                }),
            AS_OF,
            null);

    PriceHistogram histogram = priced.priceHistogram();
    assertThat(histogram.bins()).hasSize(17);
    assertThat(histogram.bins().getFirst().from()).isEqualByComparingTo("0");
    assertThat(histogram.bins().get(1).from()).isEqualByComparingTo("100");
    assertThat(histogram.bins().get(1).to()).isEqualByComparingTo("200");
    assertThat(histogram.bins().getLast().from()).isEqualByComparingTo("10000000");
    assertThat(histogram.bins().getLast().to()).isNull();
    assertThat(binCounts(histogram.bins(), PriceHistogram.Bin::count))
        .isEqualTo(Map.of(0, 1, 1, 1, 4, 1, 10, 1, 16, 2));
    assertThat(histogram.unknownCount()).isEqualTo(1);
    assertThat(priced.totals().matching()).isEqualTo(1);
  }

  /** U-SCR-16, decision 0013: the credit-enhanced count leaves out only its own filter. */
  @Test
  void creditEnhancedCountIgnoresOnlyItsOwnFilter() {
    List<ScreenerBond> rows =
        List.of(
            bond("INE000000001").rated("CRISIL", "CRISIL AA (CE)").build(),
            bond("INE000000002").rated("CARE", "CARE A(SO)").build(),
            bond("INE000000003").rated("ICRA", "[ICRA]AA").build(),
            bond("INE000000004").rated("CRISIL", "CRISIL BBB (CE)").build());

    ScreenerFacets onlyEnhanced =
        ScreenerFacets.of(rows, filters(b -> b.creditEnhancedOnly = true), AS_OF, null);
    ScreenerFacets ratedA =
        ScreenerFacets.of(
            rows, filters(b -> b.grades = Set.of(RatingGrade.AA, RatingGrade.A)), AS_OF, null);

    assertThat(onlyEnhanced.creditEnhancedCount()).isEqualTo(3);
    assertThat(onlyEnhanced.totals().matching()).isEqualTo(3);
    assertThat(ratedA.creditEnhancedCount()).isEqualTo(2);
  }

  private static List<ScreenerBond> matches(
      Collection<ScreenerBond> rows,
      Consumer<ScreenerFiltersTest.Builder> base,
      Consumer<ScreenerFiltersTest.Builder> override) {
    ScreenerBondMatcher matcher = new ScreenerBondMatcher(build(base, override), AS_OF);
    return rows.stream().filter(matcher).toList();
  }

  private static ScreenerFilters build(
      Consumer<ScreenerFiltersTest.Builder> base, Consumer<ScreenerFiltersTest.Builder> override) {
    ScreenerFiltersTest.Builder builder = new ScreenerFiltersTest.Builder();
    base.accept(builder);
    override.accept(builder);
    return builder.build();
  }

  private static ScreenerFilters filters(Consumer<ScreenerFiltersTest.Builder> set) {
    return build(set, b -> {});
  }

  private static <E extends Enum<E>> List<E> values(List<ValueCount<E>> chips) {
    return chips.stream().map(ValueCount::value).toList();
  }

  private static <E extends Enum<E>> int count(List<ValueCount<E>> chips, E value) {
    return chips.stream().filter(chip -> chip.value() == value).findFirst().orElseThrow().count();
  }

  /** Returns the non-zero bins by index. */
  private static <T> Map<Integer, Integer> binCounts(List<T> bins, Function<T, Integer> count) {
    Map<Integer, Integer> counts = new HashMap<>();
    for (int index = 0; index < bins.size(); index++) {
      if (count.apply(bins.get(index)) != 0) {
        counts.put(index, count.apply(bins.get(index)));
      }
    }
    return counts;
  }

  private static String isin(int serial) {
    return String.format("INE%09d", serial);
  }
}
