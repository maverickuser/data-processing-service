package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;

import com.bondplatform.dataprocessing.screener.domain.IssuerGroupKey;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * Test cases I-SCR-01 to I-SCR-05, I-SCR-07 and I-SCR-12 (LLD sections 20.6, 20.7 and 20.10):
 * {@code GET /v1/screener/bonds} end to end, through the origin filter and the controller, over a
 * copy loaded from seeded PostgreSQL. Also AC-7 and AC-8 (no forbidden field, no storage location
 * or source URL), U-SCR-07's caching headers on real responses, and the {@code 500} and {@code 503}
 * problems.
 */
class ScreenerBondsIT extends ScreenerHttpTest {

  private static final String MARKER = "zqxmarker";

  @Autowired private DataSource dataSource;

  /** I-SCR-01: the universe is the securities with a BSE summary in the 12 months to the anchor. */
  @Test
  void universeHoldsSecuritiesWithABseSummaryInTheTwelveMonthsToTheAnchor() throws Exception {
    LocalDate anchor = asOf().minusDays(1);
    String exactlyTwelveMonths = isin('A', 1);
    String dayLater = isin('A', 2);
    String otherExchangeOnly = isin('A', 3);
    String atTheAnchor = isin('A', 4);
    for (String isin : List.of(exactlyTwelveMonths, dayLater, otherExchangeOnly, atTheAnchor)) {
      security(isin, "ISSUER", "8");
    }
    summary(exactlyTwelveMonths, anchor.minusMonths(12), "BSE", 1L);
    summary(dayLater, anchor.minusMonths(12).plusDays(1), "BSE", 1L);
    summary(otherExchangeOnly, anchor, "NSE", 1L);
    summary(atTheAnchor, anchor, "BSE", 1L);

    JsonNode page = bonds("");

    assertThat(isins(page)).containsExactlyInAnyOrder(dayLater, atTheAnchor);
    assertThat(page.get("latestTradeDate").asString()).isEqualTo(anchor.toString());
    assertThat(page.get("asOfDate").asString()).isEqualTo(asOf().toString());
  }

  /** I-SCR-01: without any BSE summary the list is empty and has no latest trade date. */
  @Test
  void withoutABseSummaryTheListIsEmptyWithNoLatestTradeDate() throws Exception {
    security(isin('B', 1), "ISSUER", "8");
    summary(isin('B', 1), asOf().minusDays(1), "NSE", 5L);

    JsonNode page = bonds("");

    assertThat(page.get("items")).isEmpty();
    assertThat(page.get("latestTradeDate").isNull()).isTrue();
    assertThat(page.get("nextToken").isNull()).isTrue();
  }

  /** I-SCR-02: matured rows are hidden unless asked for; an active maturity range drops them. */
  @Test
  void maturedRowsAreHiddenUnlessIncludedAndNeverInAnActiveMaturityRange() throws Exception {
    String yesterday = isin('C', 1);
    String today = isin('C', 2);
    String undated = isin('C', 3);
    final String inSixMonths = isin('C', 4);
    security(yesterday, "ISSUER", "8", asOf().minusDays(1), null, null, null);
    security(today, "ISSUER", "8", asOf(), null, null, null);
    security(undated, "ISSUER", "8", null, null, null, null);
    security(inSixMonths, "ISSUER", "8", asOf().plusMonths(6), null, null, null);
    List.of(yesterday, today, undated, inSixMonths).forEach(this::traded);

    assertThat(isins(bonds(""))).containsExactlyInAnyOrder(today, undated, inSixMonths);
    JsonNode included = bonds("includeMatured=true");
    assertThat(isins(included)).containsExactlyInAnyOrder(yesterday, today, undated, inSixMonths);
    for (JsonNode item : included.get("items")) {
      assertThat(item.get("matured").asBoolean())
          .as(item.get("isin").asString())
          .isEqualTo(item.get("isin").asString().equals(yesterday));
    }
    assertThat(isins(bonds("includeMatured=true&maturityMinYears=0&maturityMaxYears=1")))
        .containsExactlyInAnyOrder(today, inSixMonths);
  }

  /** I-SCR-03 and AC-1: the default first page is the 50 best-rated rows. */
  @Test
  void defaultFirstPageIsTheFiftyBestRatedRows() throws Exception {
    String aaaEight = isin('D', 1);
    String aaaNine = isin('D', 2);
    String aaaUnknownCoupon = isin('D', 3);
    final String aaPlus = isin('D', 4);
    final String bbbMinus = isin('D', 5);
    final String defaulted = isin('D', 6);
    final String unrated = isin('D', 7);
    final String aaaNineLaterIsin = isin('D', 8);
    seedRated(aaaEight, "CRISIL AAA", "8");
    seedRated(aaaNine, "CRISIL AAA", "9");
    seedRated(aaaUnknownCoupon, "CRISIL AAA", null);
    seedRated(aaPlus, "CRISIL AA+", "7");
    seedRated(bbbMinus, "CRISIL BBB-", "12");
    seedRated(defaulted, "CRISIL D", "15");
    seedRated(unrated, null, "16");
    seedRated(aaaNineLaterIsin, "CRISIL AAA", "9");
    List<String> fillers = new ArrayList<>();
    for (int i = 0; i < 45; i++) {
      fillers.add(isin('E', i));
      seedRated(fillers.getLast(), "CRISIL AA", "8");
    }

    JsonNode first = bonds("");
    final JsonNode second = bonds("pageToken=" + first.get("nextToken").asString());

    List<String> expectedFirst = new ArrayList<>();
    expectedFirst.addAll(List.of(aaaNine, aaaNineLaterIsin, aaaEight, aaaUnknownCoupon, aaPlus));
    expectedFirst.addAll(fillers);
    assertThat(isins(first)).containsExactlyElementsOf(expectedFirst);
    assertThat(isins(second)).containsExactly(bbbMinus, defaulted, unrated);
    assertThat(second.get("nextToken").isNull()).isTrue();
    assertThat(second.at("/items/2/rating").isNull()).isTrue();
    assertThat(first.at("/items/0/rating/notch").asString()).isEqualTo("AAA");
    assertThat(first.at("/items/4/rating/notch").asString()).isEqualTo("AA+");
  }

  /** I-SCR-03: {@code sort=volume} reads the requested period's window. */
  @Test
  void volumeSortReadsEachPeriodsWindow() throws Exception {
    LocalDate anchor = asOf().minusDays(1);
    String recentAndOld = isin('F', 1);
    String recentOnly = isin('F', 2);
    String noVolume = isin('F', 3);
    for (String isin : List.of(recentAndOld, recentOnly, noVolume)) {
      security(isin, "ISSUER", "8");
    }
    summary(recentAndOld, anchor, "BSE", 5L);
    LocalDate old = anchor.minusDays(200);
    summary(recentAndOld, old, "BSE", 1000L);
    summary(recentOnly, anchor, "BSE", 50L);
    summary(noVolume, anchor, "BSE", null);

    for (VolumePeriod period : VolumePeriod.values()) {
      boolean holdsOld = period.windowStartExclusive(anchor).isBefore(old);
      JsonNode page = bonds("sort=volume&volumePeriod=" + period.wireName());

      assertThat(page.get("volumePeriod").asString()).isEqualTo(period.wireName());
      assertThat(isins(page))
          .as(period.wireName())
          .containsExactly(
              holdsOld ? recentAndOld : recentOnly, holdsOld ? recentOnly : recentAndOld, noVolume);
      assertThat(page.at("/items/" + (holdsOld ? 0 : 1) + "/tradedVolume").asLong())
          .isEqualTo(holdsOld ? 1005 : 5);
      assertThat(page.at("/items/2/tradedVolume").asLong()).isZero();
    }
  }

  /** I-SCR-03: {@code sort=issuer} is code-point order with unnamed rows last in both orders. */
  @Test
  void issuerSortIsCodePointOrderWithUnnamedRowsLast() throws Exception {
    String beta = isin('G', 1);
    String upperAlpha = isin('G', 2);
    String unnamed = isin('G', 3);
    final String lowerAlpha = isin('G', 4);
    security(beta, "beta", "8");
    security(upperAlpha, "Alpha", "8");
    security(unnamed, null, "8");
    security(lowerAlpha, "alpha", "8");
    List.of(beta, upperAlpha, unnamed, lowerAlpha).forEach(this::traded);

    assertThat(isins(bonds("sort=issuer"))).containsExactly(upperAlpha, lowerAlpha, beta, unnamed);
    assertThat(isins(bonds("sort=issuer&order=desc")))
        .containsExactly(beta, lowerAlpha, upperAlpha, unnamed);
  }

  static Stream<Arguments> filters() {
    return Stream.of(
        Arguments.of("ratingGrade=AA", List.of("B1")),
        Arguments.of("ratingGrade=AAA&ratingGrade=AA", List.of("B1", "B2")),
        Arguments.of("ratingAgency=ICRA", List.of("B1", "B2")),
        Arguments.of("ratingAgency=CARE&ratingAgency=ICRA", List.of("B1", "B2", "B4")),
        Arguments.of("ratingGrade=AA&ratingAgency=ICRA", List.of("B1")),
        Arguments.of("ratingGrade=DEFAULT", List.of()),
        Arguments.of("hideDefaults=true", List.of("B1", "B3", "B4")),
        Arguments.of("couponMax=16&couponMin=9", List.of("B1", "B2")),
        Arguments.of("couponMin=0&couponMax=16", List.of("B1", "B2", "B3", "B4")),
        Arguments.of("couponMin=7&couponMax=8", List.of("B4")),
        Arguments.of("couponMin=0&couponMax=7.5", List.of("B4")),
        Arguments.of("maturityMinYears=0&maturityMaxYears=1", List.of("B4")),
        Arguments.of("maturityMaxYears=10&maturityMinYears=2", List.of("B1")),
        Arguments.of("maturityMinYears=0&maturityMaxYears=10", List.of("B1", "B2", "B3", "B4")),
        Arguments.of("issuerType=GOVERNMENT_PSU", List.of("B3")),
        Arguments.of("issuerType=NON_PSU&issuerType=NOT_KNOWN", List.of("B1", "B2", "B4")),
        Arguments.of("security=SECURED", List.of("B1")),
        Arguments.of("seniority=SUBORDINATED", List.of("B4")),
        Arguments.of("interestFrequency=MONTHLY", List.of("B1")),
        Arguments.of("structure=NOT_KNOWN", List.of("B3")),
        Arguments.of("security=SECURED&ratingGrade=AAA", List.of()),
        Arguments.of("security=SECURED&ratingGrade=AA", List.of("B1")),
        Arguments.of("issuer=Big%20Bank%20Ltd", List.of("B1")),
        Arguments.of("issuer=BIG%20BANK%20LTD", List.of()),
        Arguments.of("issuer=Big%20Bank%20Ltd&issuer=Care%20Co", List.of("B1", "B4")),
        Arguments.of("q=bank%20BIG", List.of("B1")),
        Arguments.of("q=%25_lit", List.of("B3")),
        Arguments.of("q=_", List.of("B3")),
        Arguments.of("q=%25", List.of("B3")),
        Arguments.of("q=ine00002", List.of("B2")),
        Arguments.of("q=975004", List.of("B4")),
        Arguments.of("priceMin=100&priceMax=101.25", List.of("B1", "B2", "B3")),
        Arguments.of("priceMax=101.24", List.of()),
        Arguments.of("priceMin=0", List.of("B1", "B2", "B3")),
        Arguments.of("creditEnhanced=true", List.of("B4")),
        Arguments.of("creditEnhanced=false", List.of("B1", "B2", "B3", "B4")),
        Arguments.of("creditEnhanced=true&ratingGrade=AA", List.of()));
  }

  /** I-SCR-04: each filter alone and two together, over one seed. */
  @ParameterizedTest(name = "{0}")
  @MethodSource("filters")
  void eachFilterSelectsItsRows(String query, List<String> expected) throws Exception {
    final LocalDate anchor = asOf().minusDays(1);
    String b1 = isin('H', 1);
    String b2 = isin('H', 2);
    String b3 = isin('H', 3);
    final String b4 = isin('H', 4);
    security(b1, "Big Bank Ltd", "9", asOf().plusYears(5), "Non PSU", "Secured", "Senior");
    security(b2, "Other Co", "16.5", asOf().plusYears(1).plusMonths(6), null, null, null);
    security(b3, "%_lit Corp", null, null, " psu ", null, null);
    security(b4, "Care Co", "7.25", asOf().plusMonths(6), "Non PSU", "Unsecured", "Subordinate");
    rating(b1, "CRISIL", "CRISIL AA+");
    rating(b1, "ICRA", "ICRA A");
    rating(b2, "CRISIL", "CRISIL AAA");
    rating(b2, "ICRA", "ICRA D");
    rating(b4, "CARE", "CARE BBB (CE)");
    interest(
        b1,
        asOf().minusDays(30),
        asOf(),
        asOf().plusDays(30),
        asOf().plusDays(60),
        asOf().plusDays(90));
    for (String isin : List.of(b1, b2, b3)) {
      summary(isin, anchor, "BSE", 1L);
    }
    jdbc.sql(
            "INSERT INTO securities_data.security_daily_market_summaries (isin, trade_date,"
                + " exchange_name, security_code, source_request_id, source_file,"
                + " source_location, created_at, updated_at) VALUES (:isin, :day, 'BSE', '975004',"
                + " gen_random_uuid(), 'f.csv', '1', now(), now())")
        .param("isin", b4)
        .param("day", anchor)
        .update();
    List<String> byName = List.of(b1, b2, b3, b4);

    JsonNode page = bonds(query);

    assertThat(isins(page))
        .containsExactlyInAnyOrderElementsOf(
            expected.stream().map(name -> byName.get(name.charAt(1) - '1')).toList());
  }

  /** I-SCR-05: 120 rows page as 50, 50 and 20, and a token survives a reload of the copy. */
  @Test
  void pagesWalkEveryRowOnceAndATokenSurvivesAReload() throws Exception {
    Set<String> seeded = new HashSet<>();
    for (int i = 0; i < 120; i++) {
      String isin = isin('J', i);
      seeded.add(isin);
      seedRated(isin, "CRISIL AA", "8");
    }

    JsonNode first = bonds("ratingGrade=AA");
    advance(Duration.ofMinutes(61));
    JsonNode second = bonds("ratingGrade=AA&pageToken=" + first.get("nextToken").asString());
    JsonNode third = bonds("pageToken=" + second.get("nextToken").asString() + "&ratingGrade=AA");

    assertThat(first.get("items")).hasSize(50);
    assertThat(second.get("items")).hasSize(50);
    assertThat(third.get("items")).hasSize(20);
    assertThat(third.get("nextToken").isNull()).isTrue();
    List<String> walked = new ArrayList<>(isins(first));
    walked.addAll(isins(second));
    walked.addAll(isins(third));
    assertThat(walked).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(seeded);
  }

  /** I-SCR-05: a foreign or changed token, an unknown name and an over-long value are 400. */
  @Test
  void refusedRequestsAreBadRequestsThatNeverShowTheSentValue() throws Exception {
    for (int i = 0; i < 60; i++) {
      seedRated(isin('K', i), "CRISIL AA", "8");
    }
    String token = bonds("").get("nextToken").asString();
    String changed =
        token.substring(0, 10) + (token.charAt(10) == 'A' ? 'B' : 'A') + token.substring(11);

    assertRefused(get("/v1/screener/bonds?sort=coupon&pageToken=" + token), token, "pageToken");
    assertRefused(get("/v1/screener/bonds?pageToken=" + changed), changed, "pageToken");
    assertRefused(
        get("/v1/screener/bonds?pageToken=" + MARKER + "%2E" + MARKER), MARKER, "pageToken");
    assertRefused(get("/v1/screener/bonds?" + MARKER + "=1"), MARKER, null);
    assertRefused(get("/v1/screener/bonds?q=" + MARKER.repeat(8)), MARKER, "q");
    assertRefused(get("/v1/screener/bonds?pageToken=" + MARKER.repeat(114)), MARKER, "pageToken");
    assertRefused(get("/v1/screener/bonds?group=i." + MARKER.repeat(114)), MARKER, "group");
    assertRefused(get("/v1/screener/bonds?ratingGrade=" + MARKER), MARKER, "ratingGrade");
    assertRefused(get("/v1/screener/bonds?couponMin=10&couponMax=9"), MARKER, null);
    assertRefused(get("/v1/screener/bonds?couponMin=0.250"), "0.250", "couponMin");
    assertRefused(get("/v1/screener/bonds?groupBy=issuer&group=n"), MARKER, "group");
    assertRefused(get("/v1/screener/facets?pageToken=" + token), token, "pageToken");
  }

  /** I-SCR-07: the lead rating by agency preference, the default on record and suspension. */
  @Test
  void leadRatingFollowsAgencyPreferenceAndDefaultsOnRecordAreHidden() throws Exception {
    String crisilOverIcra = isin('L', 1);
    String icraDefault = isin('L', 2);
    final String suspended = isin('L', 3);
    seedRated(crisilOverIcra, "CRISIL AA+", "8");
    rating(crisilOverIcra, "ICRA", "ICRA A");
    seedRated(icraDefault, "CRISIL AAA", "8");
    rating(icraDefault, "ICRA", "ICRA D");
    seedRated(suspended, "CRISIL AA Suspended", "8");
    rating(suspended, "ICRA", "ICRA A+");

    JsonNode page = bonds("");

    JsonNode crisil = item(page, crisilOverIcra);
    assertThat(crisil.at("/rating/agency").asString()).isEqualTo("CRISIL");
    assertThat(crisil.at("/rating/notch").asString()).isEqualTo("AA+");
    assertThat(crisil.get("ratings"))
        .extracting(rating -> rating.get("notch").asString())
        .containsExactly("AA+", "A");
    JsonNode withDefault = item(page, icraDefault);
    assertThat(withDefault.at("/rating/grade").asString()).isEqualTo("AAA");
    assertThat(withDefault.get("defaultOnRecord").asBoolean()).isTrue();
    JsonNode next = item(page, suspended);
    assertThat(next.at("/rating/agency").asString()).isEqualTo("ICRA");
    assertThat(next.at("/rating/notch").asString()).isEqualTo("A+");
    assertThat(next.at("/ratings/0/notch").isNull()).isTrue();
    assertThat(next.at("/ratings/0/grade").asString()).isEqualTo("UNRATED");
    assertThat(isins(bonds("hideDefaults=true"))).containsExactly(crisilOverIcra, suspended);
  }

  /** I-SCR-12: one group per issuer, the unnamed group, aggregates and expansion. */
  @Test
  void groupModeAggregatesEachIssuerAndExpandsAGroup() throws Exception {
    final LocalDate anchor = asOf().minusDays(1);
    String acmeBest = isin('M', 1);
    String acmeDefault = isin('M', 2);
    String solo = isin('M', 3);
    final String unnamedOne = isin('M', 4);
    final String unnamedTwo = isin('M', 5);
    security(acmeBest, "ACME", "8", asOf().plusYears(2), "PSU", null, null);
    security(acmeDefault, "ACME", "10", asOf().plusYears(3), "Non PSU", null, null);
    security(solo, "SOLO", "7", asOf().plusYears(4), "PSU", null, null);
    security(unnamedOne, null, null);
    security(unnamedTwo, null, null);
    rating(acmeBest, "CRISIL", "CRISIL AAA");
    rating(acmeDefault, "CRISIL", "CRISIL D");
    rating(solo, "CRISIL", "CRISIL A");
    summary(acmeBest, anchor, "BSE", 3L);
    summary(acmeDefault, anchor, "BSE", 4L);
    for (String isin : List.of(solo, unnamedOne, unnamedTwo)) {
      summary(isin, anchor, "BSE", null);
    }

    JsonNode page = bonds("groupBy=issuer");

    assertThat(page.get("items")).isEmpty();
    JsonNode groups = page.get("groups");
    assertThat(groups)
        .extracting(group -> group.get("issuerName").asString(null))
        .containsExactly("ACME", "SOLO", null);
    JsonNode acme = groups.get(0);
    assertThat(acme.get("groupKey").asString()).isEqualTo(new IssuerGroupKey("ACME").encode());
    assertThat(acme.get("bondCount").asInt()).isEqualTo(2);
    assertThat(acme.at("/bestRating/notch").asString()).isEqualTo("AAA");
    assertThat(acme.at("/worstRating/notch").asString()).isEqualTo("D");
    assertThat(acme.at("/worstRating/grade").asString()).isEqualTo("DEFAULT");
    assertThat(acme.at("/couponRange/min/value").decimalValue()).isEqualByComparingTo("8");
    assertThat(acme.at("/couponRange/max/value").decimalValue()).isEqualByComparingTo("10");
    assertThat(acme.at("/maturityRange/earliest").asString())
        .isEqualTo(asOf().plusYears(2).toString());
    assertThat(acme.at("/maturityRange/latest").asString())
        .isEqualTo(asOf().plusYears(3).toString());
    assertThat(acme.get("tradedVolume").asLong()).isEqualTo(7);
    assertThat(acme.get("issuerType").asString()).isEqualTo("NOT_KNOWN");
    assertThat(acme.get("defaultOnRecordCount").asInt()).isEqualTo(1);
    assertThat(acme.get("bond").isNull()).isTrue();
    assertThat(groups.get(1).at("/bond/isin").asString()).isEqualTo(solo);
    assertThat(groups.get(1).get("issuerType").asString()).isEqualTo("GOVERNMENT_PSU");
    JsonNode unnamed = groups.get(2);
    assertThat(unnamed.get("groupKey").asString()).isEqualTo("n");
    assertThat(unnamed.get("bestRating").isNull()).isTrue();
    assertThat(unnamed.get("couponRange").isNull()).isTrue();
    assertThat(unnamed.get("maturityRange").isNull()).isTrue();

    assertThat(bonds("groupBy=issuer&sort=coupon").get("groups"))
        .extracting(group -> group.get("issuerName").asString(null))
        .containsExactly("ACME", "SOLO", null);
    assertThat(isins(bonds("group=" + acme.get("groupKey").asString())))
        .containsExactly(acmeBest, acmeDefault);
    assertThat(isins(bonds("hideDefaults=true&group=" + acme.get("groupKey").asString())))
        .containsExactly(acmeBest);
    assertThat(isins(bonds("group=n"))).containsExactlyInAnyOrder(unnamedOne, unnamedTwo);
  }

  /** I-SCR-12: an expansion pages like any list. */
  @Test
  void groupExpansionPages() throws Exception {
    for (int i = 0; i < 60; i++) {
      security(isin('N', i), "BIG ISSUER", "8");
      traded(isin('N', i));
    }
    security(isin('N', 99), "OTHER", "8");
    traded(isin('N', 99));
    String key =
        URLEncoder.encode(new IssuerGroupKey("BIG ISSUER").encode(), StandardCharsets.UTF_8);

    JsonNode groups = bonds("groupBy=issuer");
    JsonNode first = bonds("sort=issuer&group=" + key);
    JsonNode second =
        bonds("sort=issuer&group=" + key + "&pageToken=" + first.get("nextToken").asString());

    assertThat(groups.get("groups")).hasSize(2);
    assertThat(first.get("items")).hasSize(50);
    assertThat(second.get("items")).hasSize(10);
    List<String> walked = new ArrayList<>(isins(first));
    walked.addAll(isins(second));
    assertThat(walked).doesNotHaveDuplicates().hasSize(60).doesNotContain(isin('N', 99));
  }

  /** AC-7, AC-8 and LLD section 20.1: no forbidden field, location or source URL is shown. */
  @Test
  void responsesShowNoStorageLocationSourceOrForbiddenField() throws Exception {
    seedRated(isin('P', 1), "CRISIL AA", "8");
    security(isin('P', 2), "SOLE", "9");
    traded(isin('P', 2));

    for (String query : List.of("", "groupBy=issuer", "includeMatured=true&sort=price")) {
      MockHttpServletResponse response = send(get("/v1/screener/bonds?" + query));
      // Decision 0039: the sentence saying why there is no yield speaks of the yield by name
      String body =
          response.getContentAsString().replaceAll("\"noYieldReason\":(null|\"[^\"]*\"),?", "");

      assertThat(response.getStatus()).isEqualTo(200);
      assertThat(body.toLowerCase(Locale.ROOT))
          .doesNotContain("s3://")
          .doesNotContain("https://")
          .doesNotContain("data-fetch-service-artifacts")
          .doesNotContain("bse_fgroup")
          .doesNotContain("source")
          .doesNotContain("yield")
          .doesNotContain("symbol")
          .doesNotContain("outstanding")
          .doesNotContain("principal")
          .doesNotContain("bsename")
          .doesNotContain("nse");
    }
  }

  /** U-SCR-07: a preflight request gets no CORS header and no cacheable answer. */
  @Test
  void preflightRequestGetsNoCorsHeader() throws Exception {
    MockHttpServletResponse response =
        send(
            options("/v1/screener/bonds")
                .header("Origin", "https://bonds.kagent.app")
                .header("Access-Control-Request-Method", "GET"));

    assertNoCorsHeader(response);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
  }

  /** U-SCR-07: the origin check's 403 is no-store, on both routes. */
  @Test
  void refusedOriginIsANoStoreForbiddenProblem() throws Exception {
    for (String path : List.of("/v1/screener/bonds", "/v1/screener/facets")) {
      JsonNode problem =
          problem(sendAsIs(get(path + "?q=" + MARKER).header("Origin", "https://x.example")), 403);

      assertThat(problem.get("code").asString()).isEqualTo("FORBIDDEN");
    }
  }

  /**
   * LLD section 20.7, "Token length" (tech debt): a full page none of whose rows' tokens fit is a
   * {@code 500} problem that shows nothing of the cause.
   */
  @Test
  void pageWithNoRowWhoseTokenFitsIsAnInternalError() throws Exception {
    for (int i = 0; i < 51; i++) {
      security(isin('Q', i), "ॐ".repeat(300) + String.format(Locale.ROOT, "%02d", i), "8");
      traded(isin('Q', i));
    }

    JsonNode problem = problem(send(get("/v1/screener/bonds?sort=issuer")), 500);

    assertThat(problem.get("code").asString()).isEqualTo("INTERNAL_ERROR");
    assertThat(problem.get("detail").asString()).isEqualTo("The request could not be completed.");
  }

  /** LLD section 20.9: a copy whose load times out is a 503 with Retry-After and no-store. */
  @Test
  void copyWhoseLoadTimesOutIsUnavailable() throws Exception {
    seedRated(isin('R', 1), "CRISIL AA", "8");
    try (Connection locker = dataSource.getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute(
            "LOCK TABLE securities_data.security_daily_market_summaries IN ACCESS EXCLUSIVE MODE");
        MockHttpServletResponse response = send(get("/v1/screener/bonds"));

        assertThat(problem(response, 503).get("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
      } finally {
        locker.rollback();
      }
    }
    assertThat(isins(bonds(""))).containsExactly(isin('R', 1));
  }

  private void seedRated(String isin, @Nullable String rating, @Nullable String coupon) {
    security(isin, "ISSUER", coupon);
    if (rating != null) {
      rating(isin, "CRISIL", rating);
    }
    traded(isin);
  }

  private void assertRefused(
      MockHttpServletRequestBuilder request, String sent, @Nullable String named) throws Exception {
    JsonNode problem = problem(send(request), 400);
    assertThat(problem.get("code").asString()).isEqualTo("INVALID_REQUEST");
    assertThat(problem.toString()).doesNotContain(sent).doesNotContain(MARKER);
    if (named != null) {
      assertThat(problem.get("detail").asString()).contains(named);
    }
  }

  private static JsonNode item(JsonNode page, String isin) {
    for (JsonNode item : page.get("items")) {
      if (item.get("isin").asString().equals(isin)) {
        return item;
      }
    }
    throw new AssertionError("No item " + isin);
  }
}
