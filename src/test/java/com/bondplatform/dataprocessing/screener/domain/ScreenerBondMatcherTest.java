package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test case U-SCR-02 and acceptance AC-5 and AC-6: filter evaluation over in-memory rows (LLD
 * section 20.7). Each group is an OR within itself and an AND with the others.
 */
class ScreenerBondMatcherTest {

  private static final LocalDate AS_OF = LocalDate.parse("2026-11-30");

  private static final ScreenerBond CRISIL_AA_ICRA_A =
      bond("INE000000001")
          .rated("CRISIL Ratings Limited", "CRISIL AA")
          .rated("ICRA Limited", "[ICRA]A")
          .build();
  private static final ScreenerBond CRISIL_AAA_ICRA_D =
      bond("INE000000002")
          .rated("CRISIL Ratings Limited", "CRISIL AAA")
          .rated("ICRA Limited", "[ICRA]D")
          .build();
  private static final ScreenerBond CARE_AA = bond("INE000000003").rated("CARE", "CARE AA").build();
  private static final ScreenerBond UNRATED =
      bond("INE000000004").rated("CRISIL", "WITHDRAWN").build();

  @Test
  void noFiltersKeepsEveryUnmaturedRow() {
    ScreenerBond undated = bond("INE000000005").redeems(null, AS_OF).build();
    ScreenerBond today = bond("INE000000006").redeems(AS_OF, AS_OF).build();
    ScreenerBond matured = bond("INE000000007").redeems(AS_OF.minusDays(1), AS_OF).build();

    assertThat(matching(ScreenerFilters.NONE, CARE_AA, UNRATED, undated, today, matured))
        .containsExactly(CARE_AA, UNRATED, undated, today);
    assertThat(matching(filters(b -> b.includeMatured = true), undated, today, matured))
        .containsExactly(undated, today, matured);
  }

  @Test
  void ratingGradeMatchesTheLeadGradeAnyOfTheSelected() {
    assertThat(
            matching(
                filters(b -> b.grades = Set.of(RatingGrade.AA, RatingGrade.UNRATED)),
                CRISIL_AA_ICRA_A,
                CRISIL_AAA_ICRA_D,
                CARE_AA,
                UNRATED))
        .containsExactly(CRISIL_AA_ICRA_A, CARE_AA, UNRATED);
    assertThat(
            matching(
                filters(b -> b.grades = Set.of(RatingGrade.DEFAULT)), CRISIL_AAA_ICRA_D, UNRATED))
        .isEmpty();
  }

  @Test
  void ratingAgencyMatchesRowsRatedByAnySelectedAgency() {
    assertThat(
            matching(
                filters(b -> b.agencies = Set.of(RatingAgencyGroup.ICRA)),
                CRISIL_AA_ICRA_A,
                CARE_AA,
                UNRATED))
        .containsExactly(CRISIL_AA_ICRA_A);
    assertThat(
            matching(
                filters(b -> b.agencies = Set.of(RatingAgencyGroup.CARE, RatingAgencyGroup.OTHER)),
                CRISIL_AA_ICRA_A,
                CARE_AA,
                UNRATED))
        .containsExactly(CARE_AA);
  }

  @Test
  void ratingAgencyIgnoresAnAgencyWhoseRatingHasNoNotch() {
    ScreenerBond withdrawnIcra =
        bond("INE000000008")
            .rated("CRISIL", "CRISIL AA")
            .rated("ICRA Limited", "WITHDRAWN")
            .build();

    assertThat(matching(filters(b -> b.agencies = Set.of(RatingAgencyGroup.ICRA)), withdrawnIcra))
        .isEmpty();
  }

  @Test
  void groupsCombineWithAnd() {
    ScreenerFilters gradeAaRatedByIcra =
        filters(
            b -> {
              b.grades = Set.of(RatingGrade.AA);
              b.agencies = Set.of(RatingAgencyGroup.ICRA);
            });
    ScreenerBond icraAa = bond("INE000000009").rated("ICRA Limited", "[ICRA]AA").build();

    assertThat(matching(gradeAaRatedByIcra, CRISIL_AA_ICRA_A, CARE_AA, icraAa, CRISIL_AAA_ICRA_D))
        .containsExactly(CRISIL_AA_ICRA_A, icraAa);
  }

  @Test
  void hideDefaultsActsOnDefaultOnRecord() {
    ScreenerBond leadD = bond("INE000000010").rated("CARE", "CARE D").build();

    assertThat(
            matching(
                filters(b -> b.hideDefaults = true), CRISIL_AAA_ICRA_D, leadD, CRISIL_AA_ICRA_A))
        .containsExactly(CRISIL_AA_ICRA_A);
  }

  @Test
  void enumGroupsMatchAnySelectedValue() {
    ScreenerBond psuSecuredSeniorMonthlyRegular =
        bond("INE000000011")
            .issuerType(IssuerType.GOVERNMENT_PSU)
            .backing(Backing.SECURED)
            .priority(RepaymentPriority.SENIOR)
            .frequency(InterestFrequency.MONTHLY)
            .structure(Structure.REGULAR)
            .build();
    ScreenerBond unknown = bond("INE000000012").build();

    List<Consumer<ScreenerFiltersTest.Builder>> groups =
        List.of(
            b -> b.issuerTypes = Set.of(IssuerType.GOVERNMENT_PSU, IssuerType.NON_PSU),
            b -> b.backings = Set.of(Backing.SECURED, Backing.UNSECURED),
            b -> b.priorities = Set.of(RepaymentPriority.SENIOR, RepaymentPriority.SUBORDINATED),
            b -> b.frequencies = Set.of(InterestFrequency.MONTHLY, InterestFrequency.YEARLY),
            b -> b.structures = Set.of(Structure.REGULAR, Structure.ZERO_COUPON));
    for (Consumer<ScreenerFiltersTest.Builder> group : groups) {
      assertThat(matching(filters(group), psuSecuredSeniorMonthlyRegular, unknown))
          .containsExactly(psuSecuredSeniorMonthlyRegular);
    }
    assertThat(
            matching(
                filters(
                    b -> {
                      b.issuerTypes = Set.of(IssuerType.NOT_KNOWN);
                      b.backings = Set.of(Backing.NOT_KNOWN);
                      b.priorities = Set.of(RepaymentPriority.NOT_KNOWN);
                      b.frequencies = Set.of(InterestFrequency.OTHER);
                      b.structures = Set.of(Structure.NOT_KNOWN);
                    }),
                psuSecuredSeniorMonthlyRegular,
                unknown))
        .containsExactly(unknown);
  }

  @Test
  void issuerMatchesAnySelectedNameExactly() {
    ScreenerBond bank = bond("INE000000013").issuer("STATE BANK OF INDIA").build();
    ScreenerBond lowercase = bond("INE000000014").issuer("state bank of india").build();
    ScreenerBond nameless = bond("INE000000015").issuer(null).build();
    ScreenerBond other = bond("INE000000016").issuer("REC LIMITED").build();

    assertThat(
            matching(
                filters(b -> b.issuers = Set.of("STATE BANK OF INDIA", "REC LIMITED")),
                bank,
                lowercase,
                nameless,
                other))
        .containsExactly(bank, other);
  }

  @Test
  void couponRangeDropsUnknownCouponsOnlyWhenActive() {
    ScreenerBond seven = bond("INE000000017").coupon("7").build();
    ScreenerBond twenty = bond("INE000000018").coupon("20.5").build();
    ScreenerBond unknown = bond("INE000000019").coupon(null).build();

    assertThat(matching(ScreenerFilters.NONE, seven, twenty, unknown))
        .containsExactly(seven, twenty, unknown);
    assertThat(
            matching(
                filters(b -> b.coupon = new CouponRange(new BigDecimal("7"), new BigDecimal("16"))),
                seven,
                twenty,
                unknown))
        .containsExactly(seven, twenty);
    assertThat(
            matching(
                filters(b -> b.coupon = new CouponRange(BigDecimal.ZERO, new BigDecimal("15.75"))),
                seven,
                twenty,
                unknown))
        .containsExactly(seven);
  }

  @ParameterizedTest
  @CsvSource({
    "2026-11-29, false",
    "2026-11-30, true",
    "2027-11-30, true",
    "2027-12-01, false",
    ", false"
  })
  void maturesWithinOneYearPresetIsInclusiveAndNeverMatured(String redemption, boolean matches) {
    LocalDate date = redemption == null ? null : LocalDate.parse(redemption);
    ScreenerBond row = bond("INE000000020").redeems(date, AS_OF).build();
    ScreenerFilters withinOneYear =
        filters(
            b -> {
              b.maturity = new MaturityRange(BigDecimal.ZERO, BigDecimal.ONE);
              b.includeMatured = true;
            });

    assertThat(matching(withinOneYear, row)).hasSize(matches ? 1 : 0);
  }

  @Test
  void maturityRangeHasAnOpenTopAtTen() {
    ScreenerBond far = bond("INE000000021").redeems(LocalDate.parse("2060-01-01"), AS_OF).build();
    ScreenerBond near = bond("INE000000022").redeems(LocalDate.parse("2027-06-01"), AS_OF).build();
    ScreenerBond undated = bond("INE000000023").redeems(null, AS_OF).build();

    assertThat(
            matching(
                filters(b -> b.maturity = new MaturityRange(BigDecimal.ONE, new BigDecimal("10"))),
                far,
                near,
                undated))
        .containsExactly(far);
  }

  @Test
  void queryWordsMatchIssuerIsinOrScripCodeIgnoringCase() {
    ScreenerBond row =
        bond("INE831R08076").issuer("Aditya Birla Housing Finance").scripCode("976009").build();
    ScreenerBond nameless = bond("INE000000024").issuer(null).scripCode(null).build();

    for (String query :
        List.of(
            "aditya",
            "BIRLA housing",
            "ine831r",
            "976009 finance",
            "R08\t976",
            "ADITYA  birla",
            "aditya\u00A0birla")) {
      assertThat(matching(filters(b -> b.query = query), row, nameless))
          .as(query)
          .containsExactly(row);
    }
    assertThat(matching(filters(b -> b.query = "aditya tata"), row)).isEmpty();
    assertThat(matching(filters(b -> b.query = "000000024"), row, nameless))
        .containsExactly(nameless);
  }

  @ParameterizedTest
  @ValueSource(strings = {"%", "_", "a.ya", ".*", "[a]", "\\Q"})
  void queryWordsAreLiteralText(String query) {
    ScreenerBond plain = bond("INE000000025").issuer("Aditya").scripCode("1").build();
    ScreenerBond literal =
        bond("INE000000026").issuer("A%B_C a.ya .* [a] \\Q").scripCode("2").build();

    assertThat(matching(filters(b -> b.query = query), plain, literal)).containsExactly(literal);
  }

  @Test
  void queryWordLongerThanTheFieldDoesNotMatch() {
    ScreenerBond row = bond("INE000000027").issuer("AB").scripCode("1").build();

    assertThat(matching(filters(b -> b.query = "ABCDEFGHIJKLMNOPQ"), row)).isEmpty();
  }

  /** U-SCR-02, decision 0013: the price range through the matcher, ends inclusive. */
  @Test
  void priceRangeKeepsPricesWithinItsInclusiveEndsAndDropsUnknownPricesOnlyWhenActive() {
    ScreenerBond atMin = bond("INE000000101").price("1000").build();
    ScreenerBond atMax = bond("INE000000102").price("2000.00").build();
    ScreenerBond above = bond("INE000000103").price("2000.01").build();
    ScreenerBond unknown = bond("INE000000104").price(null).build();
    ScreenerBond[] rows = {atMin, atMax, above, unknown};

    assertThat(
            matching(
                filters(
                    b -> b.price = new PriceRange(new BigDecimal("1000"), new BigDecimal("2000"))),
                rows))
        .containsExactly(atMin, atMax);
    assertThat(matching(filters(b -> b.price = new PriceRange(new BigDecimal("2000"), null)), rows))
        .containsExactly(atMax, above);
    assertThat(matching(ScreenerFilters.NONE, rows)).containsExactly(rows);
  }

  /** U-SCR-02, decision 0013: creditEnhanced=true keeps marked rows; false keeps every row. */
  @Test
  void creditEnhancedKeepsOnlyMarkedRowsWhenSet() {
    ScreenerBond marked = bond("INE000000111").rated("CRISIL", "CRISIL AA (CE)").build();
    ScreenerBond plain = bond("INE000000112").rated("CRISIL", "CRISIL AA").build();

    assertThat(matching(filters(b -> b.creditEnhancedOnly = true), marked, plain))
        .containsExactly(marked);
    assertThat(matching(filters(b -> b.creditEnhancedOnly = false), marked, plain))
        .containsExactly(marked, plain);
  }

  @Test
  void queryWordsMatchBondNameShortNameAndFormerNamesIgnoringCase() {
    ScreenerBond row =
        bond("INE000000031")
            .issuer("Issuer Ltd")
            .bondName("9.25% Secured Redeemable NCD Series IV")
            .shortName("ABHFL26")
            .formerNames("Old Housing Finance", "Older Name")
            .build();
    ScreenerBond plain = bond("INE000000032").issuer("Other Ltd").build();

    for (String query :
        List.of(
            "redeemable",
            "SERIES iv",
            "abhfl",
            "old housing",
            "OLDER",
            "series ABHFL26",
            "issuer older",
            "ine000000031 abhfl26 redeemable")) {
      assertThat(matching(filters(b -> b.query = query), row, plain))
          .as(query)
          .containsExactly(row);
    }
    assertThat(matching(filters(b -> b.query = "redeemable tata"), row, plain)).isEmpty();
    assertThat(matching(filters(b -> b.query = "9.25% [a]"), row, plain)).isEmpty();
  }

  @Test
  void nullNameShortNameOrIndustryNeverMatchesAndNeverThrows() {
    ScreenerBond nothing = bond("INE000000033").issuer(null).scripCode(null).build();
    ScreenerBond blankName = bond("INE000000034").bondName("x").shortName("y").build();

    assertThat(matching(filters(b -> b.query = "x"), nothing, blankName))
        .containsExactly(blankName);
    assertThat(matching(filters(b -> b.query = "null"), nothing, blankName)).isEmpty();
    assertThat(matching(filters(b -> b.industries = Set.of("null")), nothing)).isEmpty();
    assertThat(matching(filters(b -> b.industryNotKnown = true), nothing)).containsExactly(nothing);
  }

  @Test
  void queryWordLongerThanEveryNewFieldDoesNotMatch() {
    ScreenerBond row =
        bond("INE000000035").bondName("ab").shortName("cd").formerNames("ef").build();

    assertThat(matching(filters(b -> b.query = "abc"), row)).isEmpty();
    assertThat(matching(filters(b -> b.query = "cde"), row)).isEmpty();
    assertThat(matching(filters(b -> b.query = "efg"), row)).isEmpty();
  }

  @Test
  void industryGroupMatchesSelectedNameExactlyOrMissingIndustryWhenAsked() {
    ScreenerBond finance = bond("INE000000036").industry("Housing Finance Company").build();
    ScreenerBond bank = bond("INE000000037").industry("Banking").build();
    ScreenerBond unknown = bond("INE000000038").build();

    assertThat(
            matching(
                filters(b -> b.industries = Set.of("Banking", "Housing Finance Company")),
                finance,
                bank,
                unknown))
        .containsExactly(finance, bank);
    assertThat(matching(filters(b -> b.industries = Set.of("banking")), finance, bank, unknown))
        .isEmpty();
    assertThat(matching(filters(b -> b.industryNotKnown = true), finance, bank, unknown))
        .containsExactly(unknown);
    assertThat(
            matching(
                filters(
                    b -> {
                      b.industries = Set.of("Banking");
                      b.industryNotKnown = true;
                    }),
                finance,
                bank,
                unknown))
        .containsExactly(bank, unknown);
  }

  @Test
  void taxTreatmentAndSharesListedAreChipGroupsOrWithinAndAcrossGroups() {
    ScreenerBond freeListed =
        bond("INE000000039").tax(TaxTreatment.TAX_FREE).listed(SharesListed.LISTED).build();
    ScreenerBond taxableListed =
        bond("INE000000040").tax(TaxTreatment.TAXABLE).listed(SharesListed.LISTED).build();
    ScreenerBond taxableUnlisted =
        bond("INE000000041").tax(TaxTreatment.TAXABLE).listed(SharesListed.NOT_LISTED).build();
    ScreenerBond unknown = bond("INE000000042").build();
    ScreenerBond[] rows = {freeListed, taxableListed, taxableUnlisted, unknown};

    assertThat(
            matching(
                filters(
                    b -> b.taxTreatments = Set.of(TaxTreatment.TAX_FREE, TaxTreatment.NOT_KNOWN)),
                rows))
        .containsExactly(freeListed, unknown);
    assertThat(matching(filters(b -> b.sharesListed = Set.of(SharesListed.NOT_LISTED)), rows))
        .containsExactly(taxableUnlisted);
    assertThat(
            matching(
                filters(
                    b -> {
                      b.taxTreatments = Set.of(TaxTreatment.TAXABLE);
                      b.sharesListed = Set.of(SharesListed.LISTED);
                    }),
                rows))
        .containsExactly(taxableListed);
  }

  @Test
  void newGroupsLeftUnsetKeepEveryRowWhateverItsNewFieldsHold() {
    ScreenerBond plain = bond("INE000000043").build();
    ScreenerBond full =
        bond("INE000000044")
            .industry("Banking")
            .tax(TaxTreatment.TAXABLE)
            .listed(SharesListed.LISTED)
            .build();
    ScreenerBondMatcher matcher = new ScreenerBondMatcher(ScreenerFilters.NONE, AS_OF);

    assertThat(matcher.failedFacetGroups(plain)).isZero();
    assertThat(matcher.failedFacetGroups(full)).isZero();
  }

  @Test
  void failedFacetGroupsNamesEachLeftOutGroupTheRowFails() {
    ScreenerBond row =
        bond("INE000000009")
            .issuer("Named")
            .rated("CARE", "CARE BBB")
            .coupon("3")
            .redeems(AS_OF.plusYears(5), AS_OF)
            .price("100500")
            .build();
    ScreenerFilters every =
        filters(
            b -> {
              b.grades = Set.of(RatingGrade.AAA);
              b.agencies = Set.of(RatingAgencyGroup.ICRA);
              b.issuerTypes = Set.of(IssuerType.GOVERNMENT_PSU);
              b.backings = Set.of(Backing.SECURED);
              b.priorities = Set.of(RepaymentPriority.SENIOR);
              b.frequencies = Set.of(InterestFrequency.MONTHLY);
              b.structures = Set.of(Structure.REGULAR);
              b.issuers = Set.of("Other");
              b.coupon = new CouponRange(new BigDecimal("8"), new BigDecimal("16"));
              b.maturity = new MaturityRange(BigDecimal.ZERO, BigDecimal.ONE);
              b.price = new PriceRange(null, new BigDecimal("1000"));
              b.creditEnhancedOnly = true;
              b.industries = Set.of("Banking");
              b.taxTreatments = Set.of(TaxTreatment.TAX_FREE);
              b.sharesListed = Set.of(SharesListed.LISTED);
            });
    int allGroups = 0;
    for (FacetGroup group : FacetGroup.values()) {
      assertThat(Integer.bitCount(group.bit())).isEqualTo(1);
      assertThat(allGroups & group.bit()).isZero();
      allGroups |= group.bit();
    }

    assertThat(new ScreenerBondMatcher(every, AS_OF).failedFacetGroups(row)).isEqualTo(allGroups);
    assertThat(new ScreenerBondMatcher(ScreenerFilters.NONE, AS_OF).failedFacetGroups(row))
        .isZero();
    assertThat(
            new ScreenerBondMatcher(filters(b -> b.grades = Set.of(RatingGrade.AA)), AS_OF)
                .failedFacetGroups(row))
        .isEqualTo(FacetGroup.RATING_GRADE.bit());
    assertThat(
            new ScreenerBondMatcher(filters(b -> b.industryNotKnown = true), AS_OF)
                .failedFacetGroups(bond("INE000000045").industry("Banking").build()))
        .isEqualTo(FacetGroup.INDUSTRY.bit());
    assertThat(
            new ScreenerBondMatcher(
                    filters(b -> b.taxTreatments = Set.of(TaxTreatment.TAXABLE)), AS_OF)
                .failedFacetGroups(row))
        .isEqualTo(FacetGroup.TAX_TREATMENT.bit());
    assertThat(
            new ScreenerBondMatcher(
                    filters(b -> b.sharesListed = Set.of(SharesListed.LISTED)), AS_OF)
                .failedFacetGroups(row))
        .isEqualTo(FacetGroup.SHARES_LISTED.bit());
  }

  @Test
  void failedFacetGroupsExcludesRowsFailingFiltersNoFacetLeavesOut() {
    ScreenerBond matured = bond("INE000000010").redeems(AS_OF.minusDays(1), AS_OF).build();
    ScreenerBond defaulted = bond("INE000000011").rated("ICRA", "[ICRA]D").build();
    ScreenerBond named = bond("INE000000012").issuer("Named").build();

    assertThat(new ScreenerBondMatcher(ScreenerFilters.NONE, AS_OF).failedFacetGroups(matured))
        .isEqualTo(ScreenerBondMatcher.EXCLUDED);
    assertThat(
            new ScreenerBondMatcher(filters(b -> b.hideDefaults = true), AS_OF)
                .failedFacetGroups(defaulted))
        .isEqualTo(ScreenerBondMatcher.EXCLUDED);
    assertThat(
            new ScreenerBondMatcher(filters(b -> b.query = "absent"), AS_OF)
                .failedFacetGroups(named))
        .isEqualTo(ScreenerBondMatcher.EXCLUDED);
  }

  private static ScreenerFilters filters(Consumer<ScreenerFiltersTest.Builder> set) {
    ScreenerFiltersTest.Builder builder = new ScreenerFiltersTest.Builder();
    set.accept(builder);
    return builder.build();
  }

  private static List<ScreenerBond> matching(ScreenerFilters filters, ScreenerBond... rows) {
    ScreenerBondMatcher matcher = new ScreenerBondMatcher(filters, AS_OF);
    return List.of(rows).stream().filter(matcher).toList();
  }
}
