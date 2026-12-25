package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.review.adapter.web.ReadOpenApi;
import java.net.URI;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * I-READ-06 for the screener operations of the read OpenAPI 1.8.0 (decisions 0011, 0014, 0015, 0016
 * and 0020): every response the four routes serve, {@code 200} in each mode, {@code 400}, {@code
 * 403}, {@code 404}, {@code 500} and {@code 503}, holds to the document's schema for its status and
 * content type and carries the headers it documents with their documented values. The bond details
 * are checked with the outstanding face value and purchase sums both set and {@code null}, and with
 * a yield that is shown, out of range, and not yet computed (decision 0020). A facets, bond or
 * volumes {@code 500} cannot be caused from outside; {@code HttpErrorResponsesIT} and U-SCR-07
 * check the shared problem shape and its {@code no-store}.
 */
class ScreenerContractIT extends ScreenerHttpTest {

  private static final String BONDS = "/v1/screener/bonds";
  private static final String FACETS = "/v1/screener/facets";
  private static final String BOND = "/v1/screener/bonds/{isin}";
  private static final String VOLUMES = "/v1/screener/bonds/{isin}/volumes";
  private static final String POSITION = "/v1/screener/bonds/{isin}/position";

  @Autowired private DataSource dataSource;

  private final Set<String> covered = new TreeSet<>();

  @Test
  void everyScreenerResponseHoldsToTheReadOpenApi() throws Exception {
    seed();

    check(BONDS, 200, send(get(BONDS)));
    check(BONDS, 200, send(get(URI.create(BONDS + "?sort=issuer&order=desc&volumePeriod=12M"))));
    check(BONDS, 200, send(get(URI.create(BONDS + "?includeMatured=true&ratingGrade=UNRATED"))));
    String groupKey = groupKey(check(BONDS, 200, send(get(URI.create(BONDS + "?groupBy=issuer")))));
    check(BONDS, 200, send(get(BONDS).queryParam("group", groupKey)));
    check(FACETS, 200, send(get(FACETS)));
    check(
        FACETS,
        200,
        send(get(URI.create(FACETS + "?issuer=TWO%20BOND%20ISSUER&issuerSearch=two"))));
    for (String path : List.of(BONDS, FACETS)) {
      check(path, 400, send(get(URI.create(path + "?unknown=1"))));
      check(path, 400, send(get(URI.create(path + "?couponMin=0.3"))));
      check(path, 403, sendAsIs(get(path)));
      check(path, 403, sendAsIs(get(path).header(ScreenerOriginFilter.HEADER, "wrong")));
    }
    check(BONDS, 400, send(get(BONDS).queryParam("pageToken", "changed")));
    // Decision 0020: the yield sort, a unknown sort still refused, and the yield on a row
    JsonNode byYield = JSON.readTree(check(BONDS, 200, send(get(URI.create(BONDS + "?sort=ytm")))));
    assertThat(byYield.at("/items/0/ytm/reason").isNull()).isTrue();
    assertThat(byYield.at("/items/1/ytm/reason").asString()).isEqualTo("OUT_OF_RANGE");
    // I-READ-21: a sentence exactly when the bond has no yield
    assertThat(byYield.at("/items/0/noYieldReason").isNull()).isTrue();
    assertThat(byYield.at("/items/1/noYieldReason").asString()).isNotBlank();
    check(BONDS, 200, send(get(URI.create(BONDS + "?sort=ytm&order=asc&groupBy=issuer"))));
    check(BONDS, 400, send(get(URI.create(BONDS + "?sort=yield"))));
    // Decision 0014: one bond's details, with and without payments, and its problems
    check(BOND, 200, send(get(URI.create(bond(isin('C', 1)) + "?quantity=25"))));
    check(BOND, 200, send(get(URI.create(bond(isin('C', 3))))));
    // Decision 0016: the derived values set, then null without a price or any face value
    JsonNode valued =
        JSON.readTree(check(BOND, 200, send(get(URI.create(bond(isin('C', 1)) + "?quantity=2")))));
    assertThat(valued.at("/outstandingFaceValue/basis").asString()).isEqualTo("LAST_TRADE");
    assertThat(valued.at("/cashFlows/youGetBack/comparedWithYouPay").isString()).isTrue();
    assertThat(valued.at("/yieldToMaturity/status").asString()).isEqualTo("AVAILABLE");
    JsonNode outOfRange =
        JSON.readTree(check(BOND, 200, send(get(URI.create(bond(isin('C', 2)))))));
    assertThat(outOfRange.at("/yieldToMaturity/priceDate").asString())
        .isEqualTo(asOf().minusDays(3).toString());
    assertThat(outOfRange.at("/yieldToMaturity/priceAgeDays").asInt()).isEqualTo(3);
    assertThat(outOfRange.at("/yieldToMaturity/xirr/value").isNull()).isTrue();
    assertThat(outOfRange.at("/yieldToMaturity/xirr/reason").asString()).isEqualTo("OUT_OF_RANGE");
    JsonNode unvalued = JSON.readTree(check(BOND, 200, send(get(URI.create(bond(isin('C', 5)))))));
    assertThat(unvalued.at("/yieldToMaturity/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
    assertThat(unvalued.get("outstandingFaceValue").isNull()).isTrue();
    assertThat(valued.at("/bond/noYieldReason").isNull()).isTrue();
    assertThat(outOfRange.at("/bond/noYieldReason").asString()).isNotBlank();
    assertThat(unvalued.at("/bond/noYieldReason").asString())
        .isEqualTo("The yield for the latest trade has not been worked out yet.");
    assertThat(unvalued.at("/cashFlows/youPay").isNull()).isTrue();
    assertThat(unvalued.at("/cashFlows/youGetBack").isNull()).isTrue();
    check(BOND, 400, send(get(URI.create(bond(isin('C', 1)) + "?quantity=0"))));
    check(BOND, 403, sendAsIs(get(URI.create(bond(isin('C', 1))))));
    check(BOND, 404, send(get(URI.create(bond(isin('Z', 9))))));
    // Decision 0015: a bond's and its issuer's volume series, and their problems
    check(VOLUMES, 200, send(get(URI.create(bond(isin('C', 3)) + "/volumes"))));
    check(
        VOLUMES,
        200,
        send(get(URI.create(bond(isin('C', 1)) + "/volumes?scope=ISSUER&period=12M&bucket=WEEK"))));
    // Decision 0018: chosen days and a range of the reader's own
    check(
        VOLUMES,
        200,
        send(
            get(
                URI.create(
                    bond(isin('C', 1))
                        + "/volumes?from=2020-01-01&to=2030-01-01&minUnits=0&maxUnits=5"))));
    check(VOLUMES, 400, send(get(URI.create(bond(isin('C', 1)) + "/volumes?from=2026-13-01"))));
    check(VOLUMES, 400, send(get(URI.create(bond(isin('C', 1)) + "/volumes?bucket=YEAR"))));
    check(VOLUMES, 403, sendAsIs(get(URI.create(bond(isin('C', 1)) + "/volumes"))));
    check(VOLUMES, 404, send(get(URI.create(bond(isin('Z', 9)) + "/volumes"))));
    check(VOLUMES, 404, send(get(URI.create(bond(isin('C', 3)) + "/volumes?scope=ISSUER"))));
    bondPageFields();
    unavailable();
    tokensThatCannotFit();

    assertThat(covered)
        .containsExactlyInAnyOrderElementsOf(
            ReadOpenApi.documentedResponses().stream()
                .filter(response -> response.startsWith("/v1/screener/"))
                .filter(response -> !response.equals(FACETS + " 500"))
                .filter(response -> !response.equals(BOND + " 500"))
                .filter(response -> !response.equals(VOLUMES + " 500"))
                .filter(response -> !response.equals(POSITION + " 500"))
                .toList());
  }

  /** Bonds with every attribute set and bonds with none, so both branches of each type appear. */
  private void seed() {
    security(
        isin('C', 1),
        "TWO BOND ISSUER",
        "8.75",
        asOf().plusYears(3),
        "Non PSU",
        "Secured",
        "Senior");
    rating(isin('C', 1), "CRISIL", "CRISIL AA+");
    rating(isin('C', 1), "ICRA", "ICRA AA");
    interest(isin('C', 1), asOf().plusMonths(6), asOf().plusMonths(12));
    // Without a face value, the redemption's parts are null and the interest's are not
    scheduled(isin('C', 1), "Interest", asOf().plusMonths(6), "87.50");
    scheduled(isin('C', 1), "Full Redemption", asOf().plusMonths(12), "1087.50");
    summary(isin('C', 1), asOf().minusDays(1), "BSE", 25L);
    security(isin('C', 2), "TWO BOND ISSUER", "9.10", asOf().plusYears(5), "PSU", null, null);
    rating(isin('C', 2), "CARE", "CARE D");
    summary(isin('C', 2), asOf().minusDays(3), "BSE", 4L);
    storedYield(isin('C', 1), asOf().minusDays(1), "0.081234567890", null, "HALF_YEARLY");
    storedYield(isin('C', 2), asOf().minusDays(3), "0.700000000000", "OUT_OF_RANGE", null);
    security(isin('C', 3), null, null);
    traded(isin('C', 3));
    security(isin('C', 4), "MATURED ISSUER", "7", asOf().minusYears(1), null, null, null);
    traded(isin('C', 4));
    // Decision 0016: no close price and no face value anywhere, so no derived amount
    security(isin('C', 5), null, null);
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, source_request_id, source_file, source_location,
               created_at, updated_at)
            VALUES (:isin, :tradeDate, 'BSE', :request, 'BSE_fgroup.csv', '1', now(), now())
            """)
        .param("isin", isin('C', 5))
        .param("tradeDate", asOf().minusDays(1))
        .param("request", UUID.randomUUID())
        .update();
  }

  /**
   * Decisions 0024 and 0025 (1.9.0): the bond page fields set and null on rows, facets and details
   * (a corporate guarantor named, a personal one with nothing named, options with and without a
   * first date), and the position route with a position, with a null position, and its problems.
   */
  private void bondPageFields() throws Exception {
    jdbc.sql(
            """
            UPDATE securities_data.securities
            SET security_name = 'TWO 8.75 NCD', former_issuer_name_1 = 'ONE BOND ISSUER',
                industry_basic = 'Bank', tax_free = 'Yes', issuer_cin = 'L65922MH2009PLC000001',
                issuer_nature = 'Bank', industry_macro = 'Financial Services',
                issue_mode = 'Public Issue', subscription_opening_date = DATE '2024-03-01',
                income_tax_section = '10(15)', guarantee_status = 'Guaranteed',
                redemption_type = 'Full Redemption', call_option_deadline = '16.03.2027',
                put_option_deadline = 'At the end of 36 Months'
            WHERE isin = :isin
            """)
        .param("isin", isin('C', 1))
        .update();
    jdbc.sql(
            """
            UPDATE securities_data.security_daily_market_summaries
            SET security_short_name = 'TWO8.75' WHERE isin = :isin
            """)
        .param("isin", isin('C', 1))
        .update();
    for (String[] guarantee :
        List.of(
            new String[] {"PARENT LIMITED", "Corporate"}, new String[] {"A PERSON", "Personal"})) {
      jdbc.sql(
              """
              INSERT INTO securities_data.security_guarantees
                (id, isin, guaranteed_by, guarantee_nature, other_details, guarantee_percent,
                 source_request_id, source_file, source_location, first_recorded_at)
              VALUES (:id, :isin, :by, :nature, 'deed', 50, :request, 'a.json', '$.g',
                      clock_timestamp())
              """)
          .param("id", UUID.randomUUID())
          .param("isin", isin('C', 1))
          .param("by", guarantee[0])
          .param("nature", guarantee[1])
          .param("request", UUID.randomUUID())
          .update();
    }
    advance(Duration.ofHours(2));
    JsonNode rows =
        JSON.readTree(
            check(
                BONDS,
                200,
                send(
                    get(
                        URI.create(
                            BONDS
                                + "?industry=Bank&industryNotKnown=true&taxTreatment=TAX_FREE"
                                + "&taxTreatment=NOT_KNOWN&sharesListed=LISTED"
                                + "&sharesListed=NOT_KNOWN")))));
    assertThat(rows.at("/items/0/bseShortName").asString()).isEqualTo("TWO8.75");
    check(FACETS, 200, send(get(URI.create(FACETS + "?industry=Bank&industryNotKnown=true"))));
    JsonNode detail = JSON.readTree(check(BOND, 200, send(get(URI.create(bond(isin('C', 1)))))));
    assertThat(detail.at("/guarantee/guarantors/1/name").isNull()).isTrue();
    assertThat(detail.at("/redemption/callOption/firstDate").asString()).isEqualTo("2027-03-16");
    assertThat(detail.at("/redemption/putOption/firstDate").isNull()).isTrue();
    JsonNode placed =
        JSON.readTree(
            check(
                POSITION,
                200,
                send(get(URI.create(bond(isin('C', 1)) + "/position?sort=coupon&q=two")))));
    assertThat(placed.get("position").asInt()).isPositive();
    JsonNode outside =
        JSON.readTree(
            check(POSITION, 200, send(get(URI.create(bond(isin('C', 4)) + "/position")))));
    assertThat(outside.get("position").isNull()).isTrue();
    check(POSITION, 400, send(get(URI.create(bond(isin('C', 1)) + "/position?groupBy=issuer"))));
    check(POSITION, 403, sendAsIs(get(URI.create(bond(isin('C', 1)) + "/position"))));
    check(POSITION, 404, send(get(URI.create(bond(isin('Z', 9)) + "/position"))));
  }

  /** A copy that cannot load is a {@code 503} on both routes. */
  private void unavailable() throws Exception {
    advance(Duration.ofHours(2));
    try (Connection locker = dataSource.getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute(
            "LOCK TABLE securities_data.security_daily_market_summaries IN ACCESS EXCLUSIVE MODE");
        for (String path : List.of(BONDS, FACETS)) {
          check(path, 503, send(get(path)));
        }
        check(BOND, 503, send(get(URI.create(bond(isin('C', 1))))));
        check(VOLUMES, 503, send(get(URI.create(bond(isin('C', 1)) + "/volumes"))));
        check(POSITION, 503, send(get(URI.create(bond(isin('C', 1)) + "/position"))));
      } finally {
        locker.rollback();
      }
    }
  }

  /**
   * LLD section 20.7, "Token length": a full page none of whose tokens fit is a bonds {@code 500}.
   */
  private void tokensThatCannotFit() throws Exception {
    for (int i = 0; i < 51; i++) {
      security(isin('Q', i), "ॐ".repeat(300) + String.format(Locale.ROOT, "%02d", i), "8");
      traded(isin('Q', i));
    }
    advance(Duration.ofHours(2));
    // Descending, so the 50 long names come before the seeded ones and none of the page fits
    check(BONDS, 500, send(get(URI.create(BONDS + "?sort=issuer&order=desc"))));
  }

  private String check(String path, int status, MockHttpServletResponse response) throws Exception {
    String body = response.getContentAsString();
    assertThat(response.getStatus()).as("%s: %s", path, body).isEqualTo(status);
    String contentType = Objects.requireNonNull(response.getContentType());
    assertThat(ReadOpenApi.violations(path, status, contentType, body))
        .as("%s %s: %s", path, status, body)
        .isEmpty();
    Map<String, List<String>> headers = new LinkedHashMap<>();
    for (String name : ReadOpenApi.documentedHeaders(path, status)) {
      headers.put(name, response.getHeaders(name));
    }
    assertThat(ReadOpenApi.headerViolations(path, status, headers))
        .as("%s %s headers %s", path, status, headers)
        .isEmpty();
    covered.add(path + " " + status);
    return body;
  }

  /** Stores a yield record of the bond's BSE summary; its street yield is {@code NO_PRICE}. */
  private void storedYield(
      String isin,
      LocalDate tradeDate,
      String xirr,
      @Nullable String reason,
      @Nullable String compounding) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, accrued_interest, dirty_price, vwap_price, street_yield_compounding,
               xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield,
               vwap_yield_reason, computed_at)
            VALUES (:isin, :tradeDate, 'BSE', 1, :tradeDate, 101.2500, -1.50, 99.7500, 100.00,
                    :compounding, CAST(:xirr AS NUMERIC), :reason, NULL, 'NO_PRICE',
                    0.080000000000, NULL, TIMESTAMPTZ '2026-06-15 12:00:00+00')
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("compounding", compounding)
        .param("xirr", xirr)
        .param("reason", reason)
        .update();
  }

  private void scheduled(String isin, String eventType, LocalDate dueDate, String amount) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_cash_flows
              (id, isin, source_category, event_type, due_date, amount_payable,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, 'SCHEDULE', :eventType, :dueDate, CAST(:amount AS NUMERIC),
                    :request, 'a.json', '$.s', now())
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("eventType", eventType)
        .param("dueDate", dueDate)
        .param("amount", amount)
        .param("request", UUID.randomUUID())
        .update();
  }

  private static String bond(String isin) {
    return "/v1/screener/bonds/" + isin;
  }

  private static String groupKey(String page) {
    for (var group : JSON.readTree(page).get("groups")) {
      if (group.get("bondCount").asInt() > 1) {
        return group.get("groupKey").asString();
      }
    }
    throw new AssertionError("No group of several bonds in " + page);
  }
}
