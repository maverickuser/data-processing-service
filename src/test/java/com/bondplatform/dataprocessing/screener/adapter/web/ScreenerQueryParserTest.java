package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondDetailQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondListQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.BondPositionQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.FacetsQuery;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerQueryParser.VolumesQuery;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.CouponRange;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.MaturityRange;
import com.bondplatform.dataprocessing.screener.domain.PriceRange;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RatingGrade;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerFilters;
import com.bondplatform.dataprocessing.screener.domain.ScreenerListOptions;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSort;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.SortOrder;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.VolumeBucket;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.VolumeRange;
import com.bondplatform.dataprocessing.screener.domain.VolumeScope;
import com.bondplatform.dataprocessing.screener.domain.VolumeWindow;
import com.bondplatform.dataprocessing.shared.adapter.web.ApiProblemException;
import com.bondplatform.dataprocessing.shared.adapter.web.ProblemType;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test case U-SCR-01 and acceptance AC-3: strict parsing of the screener query (LLD sections 20.7,
 * 20.8, 23.2). Every refused query is a {@code 400} whose detail never holds the value.
 */
class ScreenerQueryParserTest {

  /** Sent inside every refused value; it must never reach a problem's detail. */
  private static final String MARKER = "zqx";

  private final ScreenerQueryParser parser = new ScreenerQueryParser();

  @Test
  void emptyQueryGivesNoFilterAndDefaultOptions() {
    BondListQuery list = parser.parseBondList(Map.of());
    FacetsQuery facets = parser.parseFacets(Map.of());

    assertThat(list.filters()).isEqualTo(ScreenerFilters.NONE);
    assertThat(list.options()).isEqualTo(ScreenerListOptions.DEFAULT);
    assertThat(facets.filters()).isEqualTo(ScreenerFilters.NONE);
    assertThat(facets.issuerSearch()).isNull();
  }

  @Test
  void acceptsEveryAllowListedFilterValueOnBothRoutes() {
    Map<String, List<String>> query = new LinkedHashMap<>();
    query.put("ratingGrade", names(RatingGrade.values()));
    query.put("ratingAgency", names(RatingAgencyGroup.values()));
    query.put("issuerType", names(IssuerType.values()));
    query.put("security", names(Backing.values()));
    query.put("seniority", names(RepaymentPriority.values()));
    query.put("interestFrequency", names(InterestFrequency.values()));
    query.put("structure", names(Structure.values()));
    query.put("includeMatured", List.of("true"));
    query.put("hideDefaults", List.of("true"));

    for (ScreenerFilters filters :
        List.of(parser.parseBondList(query).filters(), parser.parseFacets(query).filters())) {
      assertThat(filters.ratingGrades()).containsExactly(RatingGrade.values());
      assertThat(filters.ratingAgencies()).containsExactlyInAnyOrder(RatingAgencyGroup.values());
      assertThat(filters.issuerTypes()).containsExactly(IssuerType.values());
      assertThat(filters.backings()).containsExactly(Backing.values());
      assertThat(filters.repaymentPriorities()).containsExactly(RepaymentPriority.values());
      assertThat(filters.interestFrequencies()).containsExactly(InterestFrequency.values());
      assertThat(filters.structures()).containsExactly(Structure.values());
      assertThat(filters.includeMatured()).isTrue();
      assertThat(filters.hideDefaults()).isTrue();
    }
  }

  @Test
  void readsFalseFlags() {
    ScreenerFilters filters =
        parser
            .parseBondList(
                Map.of("includeMatured", List.of("false"), "hideDefaults", List.of("false")))
            .filters();

    assertThat(filters.includeMatured()).isFalse();
    assertThat(filters.hideDefaults()).isFalse();
  }

  @Test
  void acceptsEverySortOrderAndVolumePeriod() {
    for (ScreenerSort sort : ScreenerSort.values()) {
      assertThat(parser.parseBondList(Map.of("sort", List.of(sort.wireName()))).options())
          .isEqualTo(
              new ScreenerListOptions(
                  sort, sort.defaultOrder(), VolumePeriod.ONE_MONTH, false, null, null));
      for (SortOrder order : SortOrder.values()) {
        ScreenerListOptions options =
            parser
                .parseBondList(
                    Map.of("sort", List.of(sort.wireName()), "order", List.of(order.wireName())))
                .options();
        assertThat(options.sort()).isEqualTo(sort);
        assertThat(options.order()).isEqualTo(order);
      }
    }
    for (VolumePeriod period : VolumePeriod.values()) {
      assertThat(
              parser
                  .parseBondList(Map.of("volumePeriod", List.of(period.wireName())))
                  .options()
                  .volumePeriod())
          .isEqualTo(period);
    }
  }

  /** Test case U-SCR-30, task D-4b: {@code sort=ytm} is accepted, highest yield first. */
  @Test
  void acceptsTheYieldSortHighestFirstByDefault() {
    assertThat(ScreenerSort.YTM.wireName()).isEqualTo("ytm");

    ScreenerListOptions options = parser.parseBondList(Map.of("sort", List.of("ytm"))).options();

    assertThat(options.sort()).isEqualTo(ScreenerSort.YTM);
    assertThat(options.order()).isEqualTo(SortOrder.DESC);
    assertThat(
            parser
                .parseBondList(Map.of("sort", List.of("ytm"), "order", List.of("asc")))
                .options()
                .order())
        .isEqualTo(SortOrder.ASC);
  }

  @Test
  void readsGroupByGroupAndPageToken() {
    assertThat(parser.parseBondList(Map.of("groupBy", List.of("issuer"))).options().groupByIssuer())
        .isTrue();

    String key = new IssuerGroupKey("ACME LIMITED").encode();
    ScreenerListOptions options =
        parser
            .parseBondList(Map.of("group", List.of(key), "pageToken", List.of("abc.def")))
            .options();

    assertThat(options.group()).isEqualTo(new IssuerGroupKey("ACME LIMITED"));
    assertThat(options.groupByIssuer()).isFalse();
    assertThat(options.pageToken()).isEqualTo("abc.def");
    assertThat(parser.parseBondList(Map.of("group", List.of("n"))).options().group())
        .isEqualTo(new IssuerGroupKey(null));
  }

  @Test
  void deDuplicatesRepeatedValues() {
    Map<String, List<String>> query = new LinkedHashMap<>();
    query.put("ratingGrade", List.of("AA", "AAA", "AA"));
    query.put("issuer", repeat("ACME", 25));
    query.put("sort", List.of("coupon", "coupon"));
    query.put("couponMin", List.of("8", "8"));
    query.put("q", List.of("acme", "acme"));
    query.put("includeMatured", List.of("true", "true"));

    BondListQuery parsed = parser.parseBondList(query);

    assertThat(parsed.filters().ratingGrades())
        .containsExactlyInAnyOrder(RatingGrade.AAA, RatingGrade.AA);
    assertThat(parsed.filters().issuers()).containsExactly("ACME");
    assertThat(parsed.options().sort()).isEqualTo(ScreenerSort.COUPON);
    assertThat(parsed.filters().couponRange().min()).isEqualByComparingTo("8");
    assertThat(parsed.filters().query()).isEqualTo("acme");
    assertThat(parsed.filters().includeMatured()).isTrue();
  }

  @Test
  void trimsQueryTextOfUnicodeWhiteSpaceAndTreatsBlankAsAbsent() {
    String nbsp = " ";
    String ideographic = "\u3000";
    assertThat(parse("q", nbsp + " acme  bank\t" + ideographic).query()).isEqualTo("acme  bank");
    assertThat(parse("q", nbsp + nbsp + " ").query()).isNull();
    assertThat(parse("q", "").query()).isNull();
    assertThat(parse("q", "x").query()).isEqualTo("x");
  }

  @Test
  void acceptsQueryTextAndIssuerSearchAtTheirCaps() {
    String sixtyFour = "a".repeat(64);
    assertThat(parse("q", " " + sixtyFour + " ").query()).isEqualTo(sixtyFour);
    assertThat(parser.parseFacets(Map.of("issuerSearch", List.of(sixtyFour))).issuerSearch())
        .isEqualTo(sixtyFour);
  }

  @Test
  void acceptsTwentyIssuersOfTwoHundredFiftySixCharacters() {
    List<String> issuers = new ArrayList<>();
    IntStream.range(0, 20).forEach(i -> issuers.add((char) ('A' + i) + "x".repeat(255)));

    assertThat(parser.parseBondList(Map.of("issuer", issuers)).filters().issuers())
        .containsExactlyInAnyOrderElementsOf(issuers);
  }

  @Test
  void treatsEmptyPageTokenAsTheFirstPage() {
    assertThat(parser.parseBondList(Map.of("pageToken", List.of(""))).options())
        .isEqualTo(ScreenerListOptions.DEFAULT);
  }

  @Test
  void acceptsGroupAndPageTokenOfMaximumLength() {
    String key = "i." + "Q".repeat(1022);
    String name = IssuerGroupKey.decode(key).orElseThrow().issuerName();
    String token = "t".repeat(1024);

    ScreenerListOptions options =
        parser.parseBondList(Map.of("group", List.of(key), "pageToken", List.of(token))).options();

    assertThat(options.group()).isEqualTo(new IssuerGroupKey(name));
    assertThat(options.pageToken()).isEqualTo(token);
  }

  @ParameterizedTest
  @CsvSource({
    "couponMin, 0, 0",
    "couponMin, 0.25, 0.25",
    "couponMin, 0.5, 0.5",
    "couponMin, 7.75, 7.75",
    "couponMin, 16.00, 16",
    "couponMax, 15.75, 15.75",
    "couponMax, 16, 16",
    "maturityMinYears, 0.50, 0.5",
    "maturityMaxYears, 10.0, 10",
    "maturityMaxYears, 9.75, 9.75"
  })
  void acceptsGridValuesWithinRange(String name, String text, String expected) {
    ScreenerFilters filters = parse(name, text);
    BigDecimal value =
        switch (name) {
          case "couponMin" -> filters.couponRange().min();
          case "couponMax" -> filters.couponRange().max();
          case "maturityMinYears" -> filters.maturityRange().minYears();
          default -> filters.maturityRange().maxYears();
        };
    assertThat(value).isEqualByComparingTo(expected);
  }

  @Test
  void acceptsEqualEnds() {
    ScreenerFilters filters =
        parser
            .parseBondList(
                Map.of(
                    "couponMin", List.of("8"),
                    "couponMax", List.of("8.00"),
                    "maturityMinYears", List.of("1"),
                    "maturityMaxYears", List.of("1")))
            .filters();

    assertThat(filters.couponRange())
        .isEqualTo(new CouponRange(new BigDecimal("8"), new BigDecimal("8.00")));
    assertThat(filters.maturityRange())
        .isEqualTo(new MaturityRange(BigDecimal.ONE, BigDecimal.ONE));
  }

  @ParameterizedTest
  @MethodSource("refusedQueries")
  void refusesWithProblemNamingAtMostTheParameter(Map<String, List<String>> query, String detail) {
    ApiProblemException problem =
        catchThrowableOfType(ApiProblemException.class, () -> parser.parseBondList(query));

    assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
    assertThat(problem.detail()).isEqualTo(detail).doesNotContain(MARKER);
    assertThat(problem.errors()).isEmpty();
  }

  static Stream<Arguments> refusedQueries() {
    return Stream.of(
        refused(Map.of(MARKER, List.of("1")), "The query has an unknown parameter."),
        refused(Map.of("Sort", List.of("rating")), "The query has an unknown parameter."),
        refused(Map.of("issuerSearch", List.of("a")), notAccepted("issuerSearch")),
        refused(Map.of("ratingGrade", List.of("AA", MARKER)), notValid("ratingGrade")),
        refused(Map.of("ratingGrade", List.of("aa")), notValid("ratingGrade")),
        refused(Map.of("ratingAgency", List.of(MARKER)), notValid("ratingAgency")),
        refused(Map.of("issuerType", List.of(MARKER)), notValid("issuerType")),
        refused(Map.of("security", List.of(MARKER)), notValid("security")),
        refused(Map.of("seniority", List.of(MARKER)), notValid("seniority")),
        refused(Map.of("interestFrequency", List.of(MARKER)), notValid("interestFrequency")),
        refused(Map.of("structure", List.of(MARKER)), notValid("structure")),
        refused(Map.of("includeMatured", List.of("TRUE" + MARKER)), notValid("includeMatured")),
        refused(Map.of("hideDefaults", List.of("1")), notValid("hideDefaults")),
        refused(Map.of("hideDefaults", List.of("")), notValid("hideDefaults")),
        refused(Map.of("includeMatured", List.of("true", "false")), oneValue("includeMatured")),
        refused(Map.of("sort", List.of(MARKER)), notValid("sort")),
        refused(Map.of("sort", List.of("YTM")), notValid("sort")),
        refused(Map.of("sort", List.of("rating", "coupon")), oneValue("sort")),
        refused(Map.of("order", List.of("ASC")), notValid("order")),
        refused(Map.of("volumePeriod", List.of("13M")), notValid("volumePeriod")),
        refused(Map.of("groupBy", List.of(MARKER)), notValid("groupBy")),
        refused(Map.of("group", List.of("i." + MARKER + "=")), notValid("group")),
        refused(Map.of("group", List.of("i." + "Q".repeat(1023))), tooLong("group")),
        refused(
            Map.of("groupBy", List.of("issuer"), "group", List.of("n")),
            "The group parameter is not accepted with groupBy."),
        refused(Map.of("pageToken", List.of(MARKER.repeat(342))), tooLong("pageToken")),
        refused(Map.of("pageToken", List.of(MARKER + "t".repeat(1022))), tooLong("pageToken")),
        refused(Map.of("includeMatured", List.of("TRUE")), notValid("includeMatured")),
        refused(Map.of("hideDefaults", List.of("True")), notValid("hideDefaults")),
        refused(Map.of("couponMin", List.of("16.25")), notValid("couponMin")),
        refused(Map.of("priceMin", List.of("-1")), notValid("priceMin")),
        refused(Map.of("priceMin", List.of("01")), notValid("priceMin")),
        refused(Map.of("priceMax", List.of("1e5")), notValid("priceMax")),
        refused(Map.of("priceMax", List.of("1.005")), notValid("priceMax")),
        refused(Map.of("priceMax", List.of("12345678901")), notValid("priceMax")),
        refused(Map.of("priceMax", List.of(MARKER)), notValid("priceMax")),
        refused(Map.of("priceMin", List.of("1", "2")), oneValue("priceMin")),
        refused(
            Map.of("priceMin", List.of("1000.5"), "priceMax", List.of("1000")),
            "The priceMin parameter must not exceed priceMax."),
        refused(Map.of("creditEnhanced", List.of("yes")), notValid("creditEnhanced")),
        refused(Map.of("maturityMinYears", List.of("10.25")), notValid("maturityMinYears")),
        refused(Map.of("q", List.of(MARKER + "a".repeat(62))), tooLong("q")),
        refused(Map.of("q", List.of("a", "b")), oneValue("q")),
        refused(Map.of("issuer", List.of("")), notValid("issuer")),
        refused(Map.of("issuer", List.of(MARKER + "x".repeat(254))), tooLong("issuer")),
        refused(Map.of("issuer", twentyOneIssuers()), "The issuer parameter has too many values."),
        refused(Map.of("couponMin", List.of("0.1")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("7.3")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("0.250")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("-0.25")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("+1")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("01")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("1e1")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("1.")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of(".5")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of(" 1")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of("１")), notValid("couponMin")),
        refused(Map.of("couponMin", List.of(MARKER)), notValid("couponMin")),
        refused(Map.of("couponMax", List.of("16.25")), notValid("couponMax")),
        refused(Map.of("couponMax", List.of("99")), notValid("couponMax")),
        refused(Map.of("couponMax", List.of("100")), notValid("couponMax")),
        refused(
            Map.of("couponMin", List.of("8.25"), "couponMax", List.of("8")),
            "The couponMin parameter must not exceed couponMax."),
        refused(
            Map.of("couponMin", List.of("16"), "couponMax", List.of("15.75")), exceed("coupon")),
        refused(Map.of("maturityMinYears", List.of("0.1")), notValid("maturityMinYears")),
        refused(Map.of("maturityMinYears", List.of("0.250")), notValid("maturityMinYears")),
        refused(Map.of("maturityMaxYears", List.of("10.25")), notValid("maturityMaxYears")),
        refused(
            Map.of("maturityMinYears", List.of("2"), "maturityMaxYears", List.of("1.75")),
            "The maturityMinYears parameter must not exceed maturityMaxYears."));
  }

  @ParameterizedTest
  @ValueSource(strings = {"sort", "order", "volumePeriod", "groupBy", "group", "pageToken"})
  void refusesEveryListParameterSentToTheFacets(String name) {
    ApiProblemException problem =
        catchThrowableOfType(
            ApiProblemException.class, () -> parser.parseFacets(Map.of(name, List.of(MARKER))));

    assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
    assertThat(problem.detail()).isEqualTo(notAccepted(name));
  }

  @Test
  void refusesFacetsQueryWithBadFilterOrLongIssuerSearch() {
    assertRefusedFacets(Map.of(MARKER, List.of("x")), "The query has an unknown parameter.");
    assertRefusedFacets(Map.of("ratingGrade", List.of(MARKER)), notValid("ratingGrade"));
    assertRefusedFacets(
        Map.of("issuerSearch", List.of(MARKER + "a".repeat(62))), tooLong("issuerSearch"));
    assertRefusedFacets(Map.of("issuerSearch", List.of("a", "b")), oneValue("issuerSearch"));
  }

  @Test
  void measuresIssuerSearchAsTheFacetsDo() {
    // A character outside the Basic Multilingual Plane is two UTF-16 units in both places
    String thirtyTwoEmoji = "😀".repeat(32);
    assertThat(parser.parseFacets(Map.of("issuerSearch", List.of(thirtyTwoEmoji))).issuerSearch())
        .isEqualTo(thirtyTwoEmoji);
    assertRefusedFacets(
        Map.of("issuerSearch", List.of(thirtyTwoEmoji + "a")), tooLong("issuerSearch"));
  }

  @Test
  void keepsIssuerSearchAsSent() {
    assertThat(parser.parseFacets(Map.of("issuerSearch", List.of(" bank "))).issuerSearch())
        .isEqualTo(" bank ");
  }

  /**
   * U-SCR-01, decision 0013: price bounds in rupees, either alone, and the credit-enhanced flag.
   */
  @Test
  void readsPriceBoundsAndCreditEnhancedFlagOnBothRoutes() {
    Map<String, List<String>> query =
        Map.of(
            "priceMin", List.of("0"),
            "priceMax", List.of("9999999999.99"),
            "creditEnhanced", List.of("true"));

    ScreenerFilters list = parser.parseBondList(query).filters();
    ScreenerFilters facets = parser.parseFacets(query).filters();

    assertThat(list.priceRange())
        .isEqualTo(new PriceRange(BigDecimal.ZERO, new BigDecimal("9999999999.99")));
    assertThat(list.creditEnhancedOnly()).isTrue();
    assertThat(facets).isEqualTo(list);
    assertThat(parse("priceMax", "1000.5").priceRange())
        .isEqualTo(new PriceRange(null, new BigDecimal("1000.5")));
    assertThat(parse("priceMin", "100").priceRange())
        .isEqualTo(new PriceRange(new BigDecimal("100"), null));
    assertThat(parse("creditEnhanced", "false").creditEnhancedOnly()).isFalse();
  }

  /** U-SCR-01, decision 0014: the bond details' path ISIN and quantity. */
  @Test
  void readsTheBondDetailIsinUppercasedAndQuantityOneByDefault() {
    assertThat(parser.parseBondDetail("ine831r08076", Map.of()))
        .isEqualTo(new BondDetailQuery(Isin.of("INE831R08076"), 1));
    assertThat(parser.parseBondDetail("INE831R08076", Map.of("quantity", List.of("10000"))))
        .isEqualTo(new BondDetailQuery(Isin.of("INE831R08076"), 10_000));
    assertThat(
            parser
                .parseBondDetail("INE831R08076", Map.of("quantity", List.of("7", "7")))
                .quantity())
        .isEqualTo(7);
  }

  /** U-SCR-01, decision 0015: a volume series' scope, period and bucket, with their defaults. */
  @Test
  void readsTheVolumesQueryWithBondThreeMonthsAndDayByDefault() {
    Isin isin = Isin.of("INE831R08076");
    assertThat(parser.parseVolumes("ine831r08076", Map.of()))
        .isEqualTo(
            new VolumesQuery(
                isin,
                VolumeScope.BOND,
                VolumeWindow.of(VolumePeriod.THREE_MONTHS),
                VolumeBucket.DAY,
                null));
    assertThat(
            parser.parseVolumes(
                "INE831R08076",
                Map.of(
                    "scope", List.of("ISSUER"),
                    "period", List.of("12M"),
                    "bucket", List.of("MONTH", "MONTH"))))
        .isEqualTo(
            new VolumesQuery(
                isin,
                VolumeScope.ISSUER,
                VolumeWindow.of(VolumePeriod.TWELVE_MONTHS),
                VolumeBucket.MONTH,
                null));
  }

  /** U-SCR-28, decision 0018: chosen days and a range of the reader's own. */
  @Test
  void readsChosenDaysAndVolumeRange() {
    VolumesQuery query =
        parser.parseVolumes(
            "INE831R08076",
            Map.of(
                "from", List.of("2026-10-01"),
                "to", List.of("2026-10-31"),
                "maxUnits", List.of("500")));

    assertThat(query.window())
        .isEqualTo(
            new VolumeWindow(null, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31")));
    assertThat(query.range()).isEqualTo(new VolumeRange(null, BigInteger.valueOf(500)));
    assertThat(parser.parseVolumes("INE831R08076", Map.of("minUnits", List.of("0"))).range())
        .isEqualTo(new VolumeRange(BigInteger.ZERO, null));
  }

  /** U-SCR-01, decision 0015: refused volume requests never show the value sent. */
  @ParameterizedTest
  @MethodSource("refusedVolumes")
  void refusesVolumesWithProblemNamingAtMostTheParameter(
      String isin, Map<String, List<String>> query, String detail) {
    ApiProblemException problem =
        catchThrowableOfType(ApiProblemException.class, () -> parser.parseVolumes(isin, query));

    assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
    assertThat(problem.detail()).isEqualTo(detail).doesNotContain(MARKER);
  }

  static Stream<Arguments> refusedVolumes() {
    String isin = "INE831R08076";
    return Stream.of(
        Arguments.of(MARKER + "831R0807", Map.of(), "The isin path segment is not valid."),
        Arguments.of(isin, Map.of(MARKER, List.of("1")), "The query has an unknown parameter."),
        Arguments.of(isin, Map.of("from", List.of(MARKER)), "The from parameter is not valid."),
        Arguments.of(isin, Map.of("to", List.of("2026-02-30")), "The to parameter is not valid."),
        Arguments.of(
            isin,
            Map.of("from", List.of("2026-10-02"), "to", List.of("2026-10-01")),
            "The from parameter must not exceed to."),
        Arguments.of(
            isin,
            Map.of("from", List.of("2026-10-02"), "period", List.of("1M")),
            "The period parameter is not accepted with from or to."),
        Arguments.of(
            isin, Map.of("minUnits", List.of("-1")), "The minUnits parameter is not valid."),
        Arguments.of(
            isin, Map.of("maxUnits", List.of("007")), "The maxUnits parameter is not valid."),
        Arguments.of(
            isin,
            Map.of("minUnits", List.of("2"), "maxUnits", List.of("1")),
            "The minUnits parameter must not exceed maxUnits."),
        Arguments.of(isin, Map.of("quantity", List.of("1")), "The query has an unknown parameter."),
        Arguments.of(isin, Map.of("scope", List.of(MARKER)), "The scope parameter is not valid."),
        Arguments.of(isin, Map.of("scope", List.of("issuer")), "The scope parameter is not valid."),
        Arguments.of(isin, Map.of("period", List.of("13M")), "The period parameter is not valid."),
        Arguments.of(isin, Map.of("period", List.of("1D")), "The period parameter is not valid."),
        Arguments.of(isin, Map.of("bucket", List.of("YEAR")), "The bucket parameter is not valid."),
        Arguments.of(
            isin,
            Map.of("bucket", List.of("DAY", "WEEK")),
            "The bucket parameter must have one value."));
  }

  /** U-SCR-01, decision 0014: refused bond detail requests never show the value sent. */
  @ParameterizedTest
  @MethodSource("refusedBondDetails")
  void refusesBondDetailWithProblemNamingAtMostTheParameter(
      String isin, Map<String, List<String>> query, String detail) {
    ApiProblemException problem =
        catchThrowableOfType(ApiProblemException.class, () -> parser.parseBondDetail(isin, query));

    assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
    assertThat(problem.detail()).isEqualTo(detail).doesNotContain(MARKER);
  }

  static Stream<Arguments> refusedBondDetails() {
    String isin = "INE831R08076";
    String badIsin = "The isin path segment is not valid.";
    return Stream.of(
        Arguments.of("INE831R0807", Map.of(), badIsin),
        Arguments.of("INE831R080767", Map.of(), badIsin),
        Arguments.of(MARKER + "831R0807", Map.of(), badIsin),
        Arguments.of("INE831R0807-", Map.of(), badIsin),
        Arguments.of(isin, Map.of(MARKER, List.of("1")), "The query has an unknown parameter."),
        Arguments.of(
            isin, Map.of("sort", List.of("rating")), "The query has an unknown parameter."),
        Arguments.of(isin, Map.of("quantity", List.of("0")), notValid("quantity")),
        Arguments.of(isin, Map.of("quantity", List.of("10001")), notValid("quantity")),
        Arguments.of(isin, Map.of("quantity", List.of("01")), notValid("quantity")),
        Arguments.of(isin, Map.of("quantity", List.of("1.5")), notValid("quantity")),
        Arguments.of(isin, Map.of("quantity", List.of("-1")), notValid("quantity")),
        Arguments.of(isin, Map.of("quantity", List.of(MARKER)), notValid("quantity")),
        Arguments.of(isin, Map.of("quantity", List.of("1", "2")), oneValue("quantity")));
  }

  /**
   * U-SCR-37 and U-SCR-40, the parser part (decision 0024): the industry group and the two chip
   * groups are read on the list, the facets and the position route, de-duplicated, and each counted
   * as one filter row.
   */
  @Test
  void readsIndustryTaxTreatmentAndSharesListedOnEveryFilterRoute() {
    Map<String, List<String>> query = new LinkedHashMap<>();
    query.put("industry", List.of("Housing Finance Company", "Bank", "Bank"));
    query.put("industryNotKnown", List.of("true"));
    query.put("taxTreatment", names(TaxTreatment.values()));
    query.put("sharesListed", List.of("NOT_LISTED", "LISTED"));

    for (ScreenerFilters filters :
        List.of(
            parser.parseBondList(query).filters(),
            parser.parseFacets(query).filters(),
            parser.parseBondPosition("INE831R08076", query).filters())) {
      assertThat(filters.industries()).containsExactlyInAnyOrder("Housing Finance Company", "Bank");
      assertThat(filters.industryNotKnown()).isTrue();
      assertThat(filters.taxTreatments()).containsExactly(TaxTreatment.values());
      assertThat(filters.sharesListed())
          .containsExactly(SharesListed.LISTED, SharesListed.NOT_LISTED);
      assertThat(filters.activeGroupCount()).isEqualTo(3);
    }
    assertThat(parse("industryNotKnown", "false").industryNotKnown()).isFalse();
    assertThat(parse("industryNotKnown", "true").activeGroupCount()).isEqualTo(1);
    assertThat(parse("industry", "Bank").activeGroupCount()).isEqualTo(1);
    assertThat(parse("taxTreatment", "TAXABLE").taxTreatments())
        .containsExactly(TaxTreatment.TAXABLE);
    assertThat(parse("sharesListed", "NOT_KNOWN").sharesListed())
        .containsExactly(SharesListed.NOT_KNOWN);
  }

  /** U-SCR-37: twenty industries of 256 characters are the caps, each kept as sent. */
  @Test
  void acceptsTwentyIndustriesOfTwoHundredFiftySixCharacters() {
    List<String> industries =
        IntStream.range(0, 20).mapToObj(i -> String.format("%03d", i) + "x".repeat(253)).toList();

    assertThat(industries).allMatch(name -> name.length() == 256);
    assertThat(parser.parseBondList(Map.of("industry", industries)).filters().industries())
        .containsExactlyInAnyOrderElementsOf(industries);
  }

  @ParameterizedTest
  @MethodSource("refusedBondPageFilters")
  void refusesBondPageFiltersNamingAtMostTheParameter(
      Map<String, List<String>> query, String detail) {
    for (Runnable route :
        List.<Runnable>of(
            () -> parser.parseBondList(query),
            () -> parser.parseFacets(query),
            () -> parser.parseBondPosition("INE831R08076", query))) {
      ApiProblemException problem = catchThrowableOfType(ApiProblemException.class, route::run);
      assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
      assertThat(problem.detail()).isEqualTo(detail).doesNotContain(MARKER);
    }
  }

  static Stream<Arguments> refusedBondPageFilters() {
    return Stream.of(
        refused(
            Map.of("industry", IntStream.range(0, 21).mapToObj(i -> MARKER + i).toList()),
            "The industry parameter has too many values."),
        refused(Map.of("industry", List.of("")), notValid("industry")),
        refused(Map.of("industry", List.of(MARKER + "x".repeat(254))), tooLong("industry")),
        refused(Map.of("industryNotKnown", List.of(MARKER)), notValid("industryNotKnown")),
        refused(Map.of("industryNotKnown", List.of("TRUE")), notValid("industryNotKnown")),
        refused(Map.of("industryNotKnown", List.of("true", "false")), oneValue("industryNotKnown")),
        refused(Map.of("taxTreatment", List.of("TAX_FREE", MARKER)), notValid("taxTreatment")),
        refused(Map.of("taxTreatment", List.of("tax_free")), notValid("taxTreatment")),
        refused(Map.of("sharesListed", List.of(MARKER)), notValid("sharesListed")),
        refused(Map.of("sharesListed", List.of("listed")), notValid("sharesListed")));
  }

  /**
   * U-SCR-39 (decision 0025): the position route reads the ISIN in upper case, every list filter
   * and the list's sort, order and volume period with the list's defaults.
   */
  @Test
  void readsThePositionQueryAsTheListReadsIt() {
    Map<String, List<String>> query = new LinkedHashMap<>();
    query.put("q", List.of(" abhfl "));
    query.put("ratingGrade", List.of("AA"));
    query.put("couponMin", List.of("7.5"));
    query.put("priceMax", List.of("100000"));
    query.put("creditEnhanced", List.of("true"));
    query.put("sort", List.of("volume"));
    query.put("volumePeriod", List.of("3M"));

    BondPositionQuery position = parser.parseBondPosition("ine831r08076", query);
    BondListQuery list = parser.parseBondList(query);

    assertThat(position.isin()).isEqualTo(Isin.of("INE831R08076"));
    assertThat(position.filters()).isEqualTo(list.filters());
    assertThat(position.sort()).isEqualTo(ScreenerSort.VOLUME);
    assertThat(position.order()).isEqualTo(list.options().order());
    assertThat(position.volumePeriod()).isEqualTo(VolumePeriod.THREE_MONTHS);

    BondPositionQuery defaults = parser.parseBondPosition("INE831R08076", Map.of());
    assertThat(defaults.filters()).isEqualTo(ScreenerFilters.NONE);
    assertThat(defaults.sort()).isEqualTo(ScreenerSort.RATING);
    assertThat(defaults.order()).isEqualTo(SortOrder.ASC);
    assertThat(defaults.volumePeriod()).isEqualTo(VolumePeriod.ONE_MONTH);
    assertThat(parser.parseBondPosition("INE831R08076", Map.of("sort", List.of("ytm"))).order())
        .isEqualTo(SortOrder.DESC);
  }

  @ParameterizedTest
  @MethodSource("refusedPositionQueries")
  void refusesPositionQueryNamingAtMostTheParameter(
      String isin, Map<String, List<String>> query, String detail) {
    ApiProblemException problem =
        catchThrowableOfType(
            ApiProblemException.class, () -> parser.parseBondPosition(isin, query));

    assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
    assertThat(problem.detail()).isEqualTo(detail).doesNotContain(MARKER);
  }

  static Stream<Arguments> refusedPositionQueries() {
    String isin = "INE831R08076";
    return Stream.of(
        Arguments.of(isin, Map.of("groupBy", List.of("issuer")), notAccepted("groupBy")),
        Arguments.of(isin, Map.of("group", List.of("n")), notAccepted("group")),
        Arguments.of(isin, Map.of("pageToken", List.of("")), notAccepted("pageToken")),
        Arguments.of(isin, Map.of("quantity", List.of("1")), notAccepted("quantity")),
        Arguments.of(isin, Map.of("issuerSearch", List.of("a")), notAccepted("issuerSearch")),
        Arguments.of(isin, Map.of(MARKER, List.of("1")), "The query has an unknown parameter."),
        Arguments.of(isin, Map.of("sort", List.of(MARKER)), notValid("sort")),
        Arguments.of(isin, Map.of("order", List.of("up")), notValid("order")),
        Arguments.of(isin, Map.of("volumePeriod", List.of("13M")), notValid("volumePeriod")),
        Arguments.of(isin, Map.of("sort", List.of("rating", "coupon")), oneValue("sort")),
        Arguments.of(
            isin, Map.of("couponMin", List.of("2"), "couponMax", List.of("1")), exceed("coupon")),
        Arguments.of(
            isin,
            Map.of("issuer", twentyOneIssuers()),
            "The issuer parameter has too many values."),
        Arguments.of("INE831R0807", Map.of(), "The isin path segment is not valid."),
        Arguments.of("INE831R0807-", Map.of(), "The isin path segment is not valid."));
  }

  private void assertRefusedFacets(Map<String, List<String>> query, String detail) {
    ApiProblemException problem =
        catchThrowableOfType(ApiProblemException.class, () -> parser.parseFacets(query));
    assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
    assertThat(problem.detail()).isEqualTo(detail).doesNotContain(MARKER);
  }

  private ScreenerFilters parse(String name, String value) {
    return parser.parseBondList(Map.of(name, List.of(value))).filters();
  }

  private static Arguments refused(Map<String, List<String>> query, String detail) {
    return Arguments.of(query, detail);
  }

  private static String notValid(String name) {
    return "The " + name + " parameter is not valid.";
  }

  private static String tooLong(String name) {
    return "The " + name + " parameter is too long.";
  }

  private static String oneValue(String name) {
    return "The " + name + " parameter must have one value.";
  }

  private static String notAccepted(String name) {
    return "The " + name + " parameter is not accepted by this route.";
  }

  private static String exceed(String range) {
    return "The " + range + "Min parameter must not exceed " + range + "Max.";
  }

  private static List<String> twentyOneIssuers() {
    return IntStream.range(0, 21).mapToObj(i -> MARKER + i).toList();
  }

  private static List<String> repeat(String value, int times) {
    return IntStream.range(0, times).mapToObj(i -> value).toList();
  }

  private static List<String> names(Enum<?>[] values) {
    return Arrays.stream(values).map(Enum::name).toList();
  }
}
