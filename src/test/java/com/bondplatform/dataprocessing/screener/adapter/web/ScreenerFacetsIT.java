package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Test cases I-SCR-01 (facets without data), I-SCR-09, I-SCR-10 and I-SCR-11 (LLD section 20.8):
 * {@code GET /v1/screener/facets} end to end over a copy loaded from seeded PostgreSQL, checked
 * against the list route served by the same copy.
 */
class ScreenerFacetsIT extends ScreenerHttpTest {

  private static final Map<String, List<String>> CHIP_GROUPS =
      Map.of(
          "ratingGrade",
          List.of("AAA", "AA", "A", "BBB", "BELOW_BBB", "DEFAULT", "UNRATED"),
          "ratingAgency",
          List.of("CRISIL", "ICRA", "INDIA_RATINGS", "CARE", "OTHER"),
          "issuerType",
          List.of("GOVERNMENT_PSU", "NON_PSU", "NOT_KNOWN"),
          "security",
          List.of("SECURED", "UNSECURED", "NOT_KNOWN"),
          "seniority",
          List.of("SENIOR", "SUBORDINATED", "NOT_KNOWN"),
          "interestFrequency",
          List.of("MONTHLY", "QUARTERLY", "HALF_YEARLY", "YEARLY", "AT_MATURITY", "OTHER"),
          "structure",
          List.of("REGULAR", "ZERO_COUPON", "PART_REPAYMENT", "NOT_KNOWN"));

  private static final Pattern AMPERSAND = Pattern.compile("&");

  private static final Set<String> A_OR_BETTER = Set.of("AAA", "AA", "A");

  /** I-SCR-01: without any BSE summary every count is zero and there is no latest trade date. */
  @Test
  void withoutABseSummaryEveryCountIsZero() throws Exception {
    security(isin('A', 1), "ISSUER", "8");

    JsonNode facets = facets("");

    assertThat(facets.get("latestTradeDate").isNull()).isTrue();
    assertThat(facets.at("/totals/matching").asInt()).isZero();
    assertThat(facets.at("/totals/ratedAOrBetter").asInt()).isZero();
    assertThat(facets.at("/totals/issuers").asInt()).isZero();
    assertThat(facets.get("issuers")).isEmpty();
    assertThat(facets.at("/couponHistogram/unknownCount").asInt()).isZero();
  }

  /** I-SCR-09: every chip, the totals and the agency counts agree with the list. */
  @Test
  void everyCountAgreesWithTheListServedByTheSameCopy() throws Exception {
    seedMix();

    for (String base : List.of("", "couponMin=8&couponMax=16", "ratingGrade=AA&security=SECURED")) {
      JsonNode facets = facets(base);
      JsonNode list = bonds(base);

      assertThat(facets.get("latestTradeDate")).isEqualTo(list.get("latestTradeDate"));
      assertThat(facets.get("asOfDate")).isEqualTo(list.get("asOfDate"));
      assertThat(facets.at("/totals/matching").asInt()).isEqualTo(list.get("items").size());
      int ratedAOrBetter = 0;
      Set<String> issuers = new HashSet<>();
      for (JsonNode item : list.get("items")) {
        if (A_OR_BETTER.contains(item.at("/rating/grade").asString(""))) {
          ratedAOrBetter++;
        }
        if (!item.get("issuerName").isNull()) {
          issuers.add(item.get("issuerName").asString());
        }
      }
      assertThat(facets.at("/totals/ratedAOrBetter").asInt()).isEqualTo(ratedAOrBetter);
      assertThat(facets.at("/totals/issuers").asInt()).isEqualTo(issuers.size());
      for (Map.Entry<String, List<String>> group : CHIP_GROUPS.entrySet()) {
        JsonNode chips = facets.at("/groups/" + group.getKey());
        assertThat(chips)
            .as(group.getKey())
            .extracting(chip -> chip.get("value").asString())
            .containsExactlyElementsOf(group.getValue());
        // Each chip counts the list with that chip as its group's only selection
        String without = withoutGroup(base, group.getKey());
        for (JsonNode chip : chips) {
          String query =
              (without.isEmpty() ? "" : without + "&")
                  + group.getKey()
                  + "="
                  + chip.get("value").asString();
          assertThat(chip.get("count").asInt())
              .as(base + " / " + query)
              .isEqualTo(bonds(query).get("items").size());
        }
      }
    }
    JsonNode all = facets("");
    int agencySum = 0;
    for (JsonNode chip : all.at("/groups/ratingAgency")) {
      agencySum += chip.get("count").asInt();
    }
    assertThat(agencySum).isGreaterThan(all.at("/totals/matching").asInt());
  }

  /** I-SCR-10: coupon and maturity bins, unknown and matured counts, and their own ranges. */
  @Test
  void histogramsBinEachValueAndIgnoreOnlyTheirOwnRange() throws Exception {
    LocalDate asOf = asOf();
    seedBinned('C', 0, "0", asOf);
    seedBinned('C', 1, "0.49", asOf.plusMonths(5));
    seedBinned('C', 2, "0.5", asOf.plusMonths(6));
    seedBinned('C', 3, "15.5", asOf.plusMonths(114));
    seedBinned('C', 4, "20", asOf.plusMonths(200));
    seedBinned('C', 5, null, null);
    seedBinned('C', 6, "8", asOf.minusDays(1));

    JsonNode all = facets("");
    assertThat(counts(all.at("/couponHistogram/bins"))).isEqualTo(binned(32, 0, 0, 1, 31, 31));
    assertThat(all.at("/couponHistogram/bins/31/from").decimalValue()).isEqualByComparingTo("15.5");
    assertThat(all.at("/couponHistogram/unknownCount").asInt()).isEqualTo(1);
    assertThat(counts(all.at("/maturityHistogram/bins"))).isEqualTo(binned(20, 0, 0, 1, 19, 19));
    assertThat(all.at("/maturityHistogram/bins/19/fromMonths").asInt()).isEqualTo(114);
    assertThat(all.at("/maturityHistogram/unknownCount").asInt()).isEqualTo(1);
    assertThat(all.at("/maturityHistogram/maturedCount").asInt()).isZero();

    JsonNode withMatured = facets("includeMatured=true");
    assertThat(withMatured.at("/maturityHistogram/maturedCount").asInt()).isEqualTo(1);
    assertThat(counts(withMatured.at("/couponHistogram/bins")))
        .isEqualTo(binned(32, 0, 0, 1, 16, 31, 31));

    JsonNode lowCoupons = facets("couponMin=0&couponMax=1");
    assertThat(lowCoupons.at("/totals/matching").asInt()).isEqualTo(3);
    assertThat(counts(lowCoupons.at("/couponHistogram/bins")))
        .isEqualTo(binned(32, 0, 0, 1, 31, 31));
    assertThat(lowCoupons.at("/couponHistogram/unknownCount").asInt()).isEqualTo(1);
    assertThat(counts(lowCoupons.at("/maturityHistogram/bins"))).isEqualTo(binned(20, 0, 0, 1));
    assertThat(lowCoupons.at("/maturityHistogram/unknownCount").asInt()).isZero();

    JsonNode withinAYear = facets("maturityMinYears=0&maturityMaxYears=1");
    assertThat(counts(withinAYear.at("/maturityHistogram/bins")))
        .isEqualTo(binned(20, 0, 0, 1, 19, 19));
    assertThat(withinAYear.at("/maturityHistogram/unknownCount").asInt()).isEqualTo(1);
    assertThat(counts(withinAYear.at("/couponHistogram/bins"))).isEqualTo(binned(32, 0, 0, 1));
    assertThat(withinAYear.at("/couponHistogram/unknownCount").asInt()).isZero();
  }

  /**
   * I-SCR-10, decision 0013: stored NUMERIC close prices land in their log-scale bins, unknown
   * prices apart, and the histogram leaves out only the price range; I-SCR-09: the credit-enhanced
   * count leaves out only its own filter.
   */
  @Test
  void priceHistogramAndCreditEnhancedCountIgnoreOnlyTheirOwnFilter() throws Exception {
    String[] prices = {"99.99", "100.00", "10000000", null};
    for (int index = 0; index < prices.length; index++) {
      String isin = isin('P', index);
      security(isin, "Priced", "8");
      priced(isin, prices[index]);
    }
    rating(isin('P', 0), "CRISIL", "CRISIL AA (CE)");
    rating(isin('P', 1), "CARE", "CARE A (SO)");
    rating(isin('P', 2), "ICRA", "ICRA AA");

    JsonNode all = facets("");
    assertThat(counts(all.at("/priceHistogram/bins"))).isEqualTo(binned(17, 0, 1, 16));
    assertThat(all.at("/priceHistogram/unknownCount").asInt()).isEqualTo(1);
    assertThat(all.at("/creditEnhancedCount").asInt()).isEqualTo(2);

    JsonNode cheap = facets("priceMax=100&creditEnhanced=true");
    assertThat(cheap.at("/totals/matching").asInt()).isEqualTo(2);
    assertThat(counts(cheap.at("/priceHistogram/bins"))).isEqualTo(binned(17, 0, 1));
    assertThat(cheap.at("/priceHistogram/unknownCount").asInt()).isZero();
    assertThat(cheap.at("/creditEnhancedCount").asInt()).isEqualTo(2);

    JsonNode rated = facets("ratingGrade=AA");
    assertThat(rated.at("/creditEnhancedCount").asInt()).isEqualTo(1);
  }

  private void priced(String isin, @Nullable String closePrice) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, security_code, close_price, traded_volume,
               face_value, source_request_id, source_file, source_location, created_at,
               updated_at)
            VALUES (:isin, :tradeDate, 'BSE', '974000', CAST(:price AS NUMERIC), 1, 1000,
                    gen_random_uuid(), 'f.csv', '1', now(), now())
            """)
        .param("isin", isin)
        .param("tradeDate", asOf().minusDays(1))
        .param("price", closePrice)
        .update();
  }

  /** I-SCR-11: the 40 largest issuers, the search, and the selected issuers added. */
  @Test
  void issuersAreTheFortyLargestWithSelectedOnesAdded() throws Exception {
    for (int issuer = 1; issuer <= 42; issuer++) {
      int bonds = issuer <= 10 ? 3 : 1;
      for (int bond = 0; bond < bonds; bond++) {
        String isin = isin((char) ('A' + bond), issuer);
        security(isin, name(issuer), "8");
        traded(isin);
      }
    }
    security(isin('Z', 1), null, "8");
    traded(isin('Z', 1));

    JsonNode all = facets("");
    List<String> expected = new ArrayList<>();
    for (int issuer = 1; issuer <= 40; issuer++) {
      expected.add(name(issuer));
    }
    assertThat(names(all)).containsExactlyElementsOf(expected);
    assertThat(all.at("/issuers/0/count").asInt()).isEqualTo(3);
    assertThat(all.at("/issuers/39/count").asInt()).isEqualTo(1);
    assertThat(all.at("/totals/issuers").asInt()).isEqualTo(42);

    JsonNode selected = facets("issuer=" + name(42) + "&issuer=NOBODY");
    List<String> withSelected = new ArrayList<>(expected);
    withSelected.addAll(List.of(name(42), "NOBODY"));
    assertThat(names(selected)).containsExactlyElementsOf(withSelected);
    assertThat(selected.at("/issuers/41/count").asInt()).isZero();
    assertThat(selected.at("/totals/matching").asInt()).isEqualTo(1);

    JsonNode searched = facets("issuerSearch=iss-0&issuer=" + name(42));
    List<String> found = new ArrayList<>();
    for (int issuer = 1; issuer <= 9; issuer++) {
      found.add(name(issuer));
    }
    found.add(name(42));
    assertThat(names(searched)).containsExactlyElementsOf(found);
  }

  /** Bonds across every chip group, some rated by several agencies, one without an issuer. */
  private void seedMix() {
    LocalDate asOf = asOf();
    String x1 = isin('M', 1);
    security(
        x1,
        "ALPHA",
        "8",
        asOf.plusYears(3),
        "Public Sector Undertaking (PSU)",
        "Secured",
        "Senior");
    rating(x1, "CRISIL", "CRISIL AAA");
    rating(x1, "ICRA", "ICRA AA");
    interest(x1, asOf.minusDays(30), asOf, asOf.plusDays(30), asOf.plusDays(60));
    String x2 = isin('M', 2);
    security(x2, "ALPHA", "9", asOf.plusYears(1), "Non PSU", "Unsecured", "Subordinated");
    rating(x2, "ICRA", "ICRA AA");
    String x3 = isin('M', 3);
    security(x3, "BETA", "10", asOf.plusYears(2), null, "Secured", null);
    rating(x3, "CARE", "CARE AA-");
    String x4 = isin('M', 4);
    security(x4, "GAMMA", "12", null, "PSU", null, "Senior");
    rating(x4, "CRISIL", "CRISIL BBB");
    String x5 = isin('M', 5);
    security(x5, "GAMMA", null, asOf.plusYears(6), null, "Unsecured", null);
    rating(x5, "CRISIL", "CRISIL BB");
    String x6 = isin('M', 6);
    security(x6, null, "14", asOf.plusYears(4), "Non PSU", null, null);
    rating(x6, "CRISIL", "CRISIL D");
    String x7 = isin('M', 7);
    security(x7, "DELTA", "0", asOf.plusYears(1), null, "Secured", null);
    String x8 = isin('M', 8);
    security(x8, "DELTA", "9.5", asOf.plusYears(8), null, "Secured", "Senior");
    rating(x8, "ACUITE", "ACUITE AA");
    rating(x8, "CRISIL", "CRISIL A");
    rating(x8, "INDIA RATINGS", "IND AA+");
    for (String isin : List.of(x1, x2, x3, x4, x5, x6, x7, x8)) {
      traded(isin);
    }
  }

  private void seedBinned(
      char letter, int number, @Nullable String coupon, @Nullable LocalDate redemptionDate) {
    String isin = isin(letter, number);
    security(isin, "ISSUER", coupon, redemptionDate, null, null, null);
    traded(isin);
  }

  private static String withoutGroup(String query, String group) {
    List<String> kept = new ArrayList<>();
    for (String parameter : AMPERSAND.splitAsStream(query).toList()) {
      if (!parameter.isEmpty() && !parameter.startsWith(group + "=")) {
        kept.add(parameter);
      }
    }
    return String.join("&", kept);
  }

  private static List<Integer> counts(JsonNode bins) {
    List<Integer> counts = new ArrayList<>();
    bins.forEach(bin -> counts.add(bin.get("count").asInt()));
    return counts;
  }

  /** A list of {@code size} counts with one added for every bin index given. */
  private static List<Integer> binned(int size, int... indexes) {
    List<Integer> counts = new ArrayList<>(Collections.nCopies(size, 0));
    for (int index : indexes) {
      counts.set(index, counts.get(index) + 1);
    }
    return counts;
  }

  private static List<String> names(JsonNode facets) {
    List<String> names = new ArrayList<>();
    facets.get("issuers").forEach(issuer -> names.add(issuer.get("name").asString()));
    return names;
  }

  private static String name(int issuer) {
    return String.format(Locale.ROOT, "ISS-%02d", issuer);
  }
}
