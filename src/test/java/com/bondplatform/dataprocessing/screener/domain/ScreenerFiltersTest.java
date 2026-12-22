package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test case U-SCR-02: {@code ScreenerFilters.activeGroupCount} and caps (LLD sections 20.7, 20.10).
 */
class ScreenerFiltersTest {

  @Test
  void countsNothingByDefault() {
    assertThat(ScreenerFilters.NONE.activeGroupCount()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("eachFilterRowSet")
  void countsEachFilterRowOnce(String row, Consumer<Builder> set) {
    Builder builder = new Builder();
    set.accept(builder);

    assertThat(builder.build().activeGroupCount()).isEqualTo(1);
  }

  @Test
  void countsAllEighteenRows() {
    Builder all = new Builder();
    eachFilterRowSet().forEach(arguments -> setter(arguments).accept(all));

    assertThat(all.build().activeGroupCount()).isEqualTo(18);
  }

  @Test
  void countsGroupOnceWhateverHowManyValuesItHolds() {
    Builder builder = new Builder();
    builder.grades = Set.of(RatingGrade.values());
    builder.agencies = Set.of(RatingAgencyGroup.CRISIL, RatingAgencyGroup.ICRA);

    assertThat(builder.build().activeGroupCount()).isEqualTo(2);
  }

  @Test
  void doesNotCountWholeRanges() {
    Builder builder = new Builder();
    builder.coupon = new CouponRange(new BigDecimal("0.00"), new BigDecimal("16.00"));
    builder.maturity = new MaturityRange(new BigDecimal("0.0"), new BigDecimal("10.0"));

    assertThat(builder.build().activeGroupCount()).isZero();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " bank",
        "bank ",
        "zzz ",
        "\u00A0",
        "\u00A0\u2003\u00A0",
        "\u00A0bank",
        "bank\u2003",
        "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
      })
  void rejectsQueryOutsideItsCap(String query) {
    Builder builder = new Builder();
    builder.query = query;

    assertThatIllegalArgumentException().isThrownBy(builder::build);
  }

  @Test
  void splitsQueryWordsAtEveryUnicodeWhitespaceRun() {
    Builder builder = new Builder();
    builder.query = "aditya\u00A0 birla\thousing";

    assertThat(builder.build().queryWords()).containsExactly("aditya", "birla", "housing");
    assertThat(ScreenerFilters.NONE.queryWords()).isEmpty();
  }

  @Test
  void acceptsQueryAtItsCap() {
    Builder builder = new Builder();
    builder.query = "x".repeat(64);

    assertThat(builder.build().query()).hasSize(64);
  }

  @Test
  void rejectsIssuersOutsideTheirCaps() {
    Builder tooMany = new Builder();
    tooMany.issuers = Set.copyOf(IntStream.range(0, 21).mapToObj(i -> "ISSUER " + i).toList());
    Builder empty = new Builder();
    empty.issuers = Set.of("");
    Builder tooLong = new Builder();
    tooLong.issuers = Set.of("x".repeat(257));
    Builder atCaps = new Builder();
    atCaps.issuers = Set.copyOf(IntStream.range(0, 20).mapToObj(i -> i + "x".repeat(250)).toList());

    assertThatIllegalArgumentException().isThrownBy(tooMany::build);
    assertThatIllegalArgumentException().isThrownBy(empty::build);
    assertThatIllegalArgumentException().isThrownBy(tooLong::build);
    assertThat(atCaps.build().issuers()).hasSize(20);
  }

  @Test
  void countsTheIndustryGroupOnceWhateverItHolds() {
    Builder notKnownOnly = new Builder();
    notKnownOnly.industryNotKnown = true;
    Builder both = new Builder();
    both.industries = Set.of("Banking", "Housing Finance Company");
    both.industryNotKnown = true;

    assertThat(notKnownOnly.build().activeGroupCount()).isEqualTo(1);
    assertThat(both.build().activeGroupCount()).isEqualTo(1);
  }

  @Test
  void rejectsIndustriesOutsideTheirCaps() {
    Builder tooMany = new Builder();
    tooMany.industries = Set.copyOf(IntStream.range(0, 21).mapToObj(i -> "I" + i).toList());
    Builder empty = new Builder();
    empty.industries = Set.of("");
    Builder tooLong = new Builder();
    tooLong.industries = Set.of("x".repeat(257));
    Builder atCaps = new Builder();
    atCaps.industries =
        Set.copyOf(IntStream.range(0, 20).mapToObj(i -> i + "x".repeat(250)).toList());

    assertThatIllegalArgumentException().isThrownBy(tooMany::build);
    assertThatIllegalArgumentException().isThrownBy(empty::build);
    assertThatIllegalArgumentException().isThrownBy(tooLong::build);
    assertThat(atCaps.build().industries()).hasSize(20);
  }

  @Test
  void keepsUnmodifiableCopiesOfTheDecision0024Groups() {
    Set<String> industries = new HashSet<>(Set.of("A"));
    Set<TaxTreatment> taxes = new HashSet<>(Set.of(TaxTreatment.TAXABLE));
    Set<SharesListed> listed = new HashSet<>(Set.of(SharesListed.LISTED));
    Builder builder = new Builder();
    builder.industries = industries;
    builder.taxTreatments = taxes;
    builder.sharesListed = listed;

    final ScreenerFilters filters = builder.build();
    industries.add("B");
    taxes.add(TaxTreatment.TAX_FREE);
    listed.add(SharesListed.NOT_LISTED);

    assertThat(filters.industries()).containsExactly("A");
    assertThat(filters.taxTreatments()).containsExactly(TaxTreatment.TAXABLE);
    assertThat(filters.sharesListed()).containsExactly(SharesListed.LISTED);
    assertThat(ScreenerFilters.NONE.industries()).isEmpty();
    assertThat(ScreenerFilters.NONE.industryNotKnown()).isFalse();
  }

  @Test
  void keepsUnmodifiableCopies() {
    Set<String> issuers = new HashSet<>(Set.of("A"));
    Set<Structure> structures = new HashSet<>(Set.of(Structure.REGULAR));
    Builder builder = new Builder();
    builder.issuers = issuers;
    builder.structures = structures;

    ScreenerFilters filters = builder.build();
    issuers.add("B");
    structures.add(Structure.ZERO_COUPON);

    assertThat(filters.issuers()).containsExactly("A");
    assertThat(filters.structures()).containsExactly(Structure.REGULAR);
    assertThatThrownBy(() -> filters.ratingGrades().add(RatingGrade.AAA))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  static Stream<Arguments> eachFilterRowSet() {
    return Stream.of(
        row("q", b -> b.query = "bank"),
        row("issuer", b -> b.issuers = Set.of("ISSUER")),
        row("ratingGrade", b -> b.grades = Set.of(RatingGrade.AA)),
        row("ratingAgency", b -> b.agencies = Set.of(RatingAgencyGroup.ICRA)),
        row("coupon", b -> b.coupon = new CouponRange(BigDecimal.ZERO, new BigDecimal("15.75"))),
        row("maturity", b -> b.maturity = new MaturityRange(BigDecimal.ZERO, BigDecimal.ONE)),
        row("includeMatured", b -> b.includeMatured = true),
        row("issuerType", b -> b.issuerTypes = Set.of(IssuerType.GOVERNMENT_PSU)),
        row("security", b -> b.backings = Set.of(Backing.SECURED)),
        row("seniority", b -> b.priorities = Set.of(RepaymentPriority.SENIOR)),
        row("interestFrequency", b -> b.frequencies = Set.of(InterestFrequency.MONTHLY)),
        row("structure", b -> b.structures = Set.of(Structure.REGULAR)),
        row("hideDefaults", b -> b.hideDefaults = true),
        row("price", b -> b.price = new PriceRange(new BigDecimal("1000"), null)),
        row("creditEnhanced", b -> b.creditEnhancedOnly = true),
        row("industry", b -> b.industries = Set.of("Housing Finance Company")),
        row("taxTreatment", b -> b.taxTreatments = Set.of(TaxTreatment.TAX_FREE)),
        row("sharesListed", b -> b.sharesListed = Set.of(SharesListed.LISTED)));
  }

  private static Arguments row(String name, Consumer<Builder> set) {
    return Arguments.of(name, set);
  }

  @SuppressWarnings("unchecked")
  private static Consumer<Builder> setter(Arguments arguments) {
    return (Consumer<Builder>) arguments.get()[1];
  }

  /** Every filter row at its default; tests set one field at a time. */
  static final class Builder {
    @Nullable String query;
    Set<String> issuers = Set.of();
    Set<RatingGrade> grades = Set.of();
    Set<RatingAgencyGroup> agencies = Set.of();
    CouponRange coupon = CouponRange.WHOLE;
    MaturityRange maturity = MaturityRange.WHOLE;
    boolean includeMatured;
    Set<IssuerType> issuerTypes = Set.of();
    Set<Backing> backings = Set.of();
    Set<RepaymentPriority> priorities = Set.of();
    Set<InterestFrequency> frequencies = Set.of();
    Set<Structure> structures = Set.of();
    boolean hideDefaults;
    PriceRange price = PriceRange.WHOLE;
    boolean creditEnhancedOnly;
    Set<String> industries = Set.of();
    boolean industryNotKnown;
    Set<TaxTreatment> taxTreatments = Set.of();
    Set<SharesListed> sharesListed = Set.of();

    ScreenerFilters build() {
      return new ScreenerFilters(
          query,
          issuers,
          grades,
          agencies,
          coupon,
          maturity,
          includeMatured,
          issuerTypes,
          backings,
          priorities,
          frequencies,
          structures,
          hideDefaults,
          price,
          creditEnhancedOnly,
          industries,
          industryNotKnown,
          taxTreatments,
          sharesListed);
    }
  }
}
