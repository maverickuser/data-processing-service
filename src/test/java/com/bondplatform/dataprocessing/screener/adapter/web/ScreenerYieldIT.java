package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.review.adapter.web.ReadOpenApi;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * Test case I-SCR-19 (decision 0020, LLD sections 20.7 and 20.12), end to end through the Spring
 * context and PostgreSQL with a fixed clock: stored yield records appear as {@code ytm} on the list
 * and {@code yieldToMaturity} on the details, an {@code OUT_OF_RANGE} record answers {@code null}
 * with its reason, a bond without a record answers {@code NOT_YET_COMPUTED}, and {@code sort=ytm}
 * orders the available yields with every unavailable one last. Every response also holds to the
 * read OpenAPI.
 */
class ScreenerYieldIT extends ScreenerHttpTest {

  // The unavailable ones have the lowest ISINs, so only the sort puts them last
  private static final String OUT_OF_RANGE = isin('Y', 0);
  private static final String NONE = isin('Y', 1);
  private static final String HIGH = isin('Y', 2);
  private static final String TIE_FIRST = isin('Y', 3);
  private static final String TIE_SECOND = isin('Y', 4);
  private static final String LOW = isin('Y', 5);
  // Last traded two days before the anchor date, so its price date is not the anchor's
  private static final String EARLIER = isin('Y', 6);
  private static final String DIRTY = isin('Y', 7);
  private static final String TOO_CLOSE = isin('W', 0);

  @Test
  void yieldsAreServedOnTheListAndTheDetailsAndSortedWithUnavailableLast() throws Exception {
    seed();

    JsonNode page = bonds("sort=ytm");
    assertThat(isins(page))
        .containsExactly(HIGH, TIE_FIRST, TIE_SECOND, LOW, EARLIER, OUT_OF_RANGE, NONE);
    assertThat(page.at("/items/0/ytm/value").toString()).isEqualTo("0.091234567890");
    assertThat(page.at("/items/0/ytm/percent").toString()).isEqualTo("9.12");
    assertThat(page.at("/items/0/ytm/reason").isNull()).isTrue();
    assertThat(page.at("/items/5/ytm/value").isNull()).isTrue();
    assertThat(page.at("/items/5/ytm/percent").isNull()).isTrue();
    assertThat(page.at("/items/5/ytm/reason").asString()).isEqualTo("OUT_OF_RANGE");
    assertThat(page.at("/items/6/ytm/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
    // Equal yields keep ISIN order in both orders; the unavailable stay last in both
    assertThat(isins(bonds("sort=ytm&order=asc")))
        .containsExactly(EARLIER, LOW, TIE_FIRST, TIE_SECOND, HIGH, OUT_OF_RANGE, NONE);

    JsonNode available = details(HIGH);
    assertThat(available.at("/yieldToMaturity/status").asString()).isEqualTo("AVAILABLE");
    assertThat(available.at("/yieldToMaturity/xirr/percent").toString()).isEqualTo("9.12");
    assertThat(available.at("/yieldToMaturity/streetYieldCompounding").asString())
        .isEqualTo("HALF_YEARLY");
    assertThat(available.at("/yieldToMaturity/accruedInterest").toString()).isEqualTo("-1.50");
    assertThat(available.at("/yieldToMaturity/dirtyPrice").toString()).isEqualTo("99.7500");
    assertThat(available.at("/yieldToMaturity/priceDate").asString())
        .isEqualTo(asOf().minusDays(1).toString());
    assertThat(available.at("/yieldToMaturity/priceAgeDays").asInt()).isEqualTo(1);
    JsonNode earlier = details(EARLIER);
    assertThat(earlier.get("latestTradeDate").asString()).isEqualTo(asOf().minusDays(1).toString());
    assertThat(earlier.at("/yieldToMaturity/priceDate").asString())
        .isEqualTo(asOf().minusDays(3).toString());
    assertThat(earlier.at("/yieldToMaturity/priceAgeDays").asInt()).isEqualTo(3);
    assertThat(earlier.get("lastTradeAgeDays").asInt()).isEqualTo(3);
    JsonNode outOfRange = details(OUT_OF_RANGE);
    assertThat(outOfRange.at("/yieldToMaturity/status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(outOfRange.at("/yieldToMaturity/xirr/value").isNull()).isTrue();
    assertThat(outOfRange.at("/yieldToMaturity/xirr/reason").asString()).isEqualTo("OUT_OF_RANGE");
    JsonNode none = details(NONE);
    assertThat(none.at("/yieldToMaturity/status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(none.at("/yieldToMaturity/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
    assertThat(none.at("/yieldToMaturity/settlementDate").isNull()).isTrue();
  }

  @Test
  void everyYieldResponseHoldsToTheReadOpenApi() throws Exception {
    seed();
    List<String> paths =
        List.of(
            "/v1/screener/bonds?sort=ytm",
            "/v1/screener/bonds?sort=ytm&order=asc&groupBy=issuer",
            "/v1/screener/bonds/" + HIGH,
            "/v1/screener/bonds/" + EARLIER,
            "/v1/screener/bonds/" + OUT_OF_RANGE,
            "/v1/screener/bonds/" + NONE);

    for (String path : paths) {
      MockHttpServletResponse response = send(get(URI.create(path)));
      assertThat(response.getStatus()).as(path).isEqualTo(200);
      String template = path.contains("?") ? "/v1/screener/bonds" : "/v1/screener/bonds/{isin}";
      assertThat(
              ReadOpenApi.violations(
                  template,
                  200,
                  String.valueOf(response.getContentType()),
                  response.getContentAsString()))
          .as(path)
          .isEmpty();
    }
  }

  /** Test case I-READ-13: the stored price basis is served, and is null for version 1 or none. */
  @Test
  void priceBasisIsServedFromTheStoredRecordAndNullForVersionOneOrNone() throws Exception {
    seed();
    security(DIRTY, "YIELD ISSUER " + DIRTY, "8", asOf().plusYears(3), null, null, null);
    traded(DIRTY);
    basisRecord(DIRTY, 3, "DIRTY", "SOURCE");
    basisRecord(HIGH, 1, "DIRTY", "SOURCE");

    JsonNode dirty = details(DIRTY);
    assertThat(dirty.at("/yieldToMaturity/priceBasis").asString()).isEqualTo("DIRTY");
    assertThat(dirty.at("/yieldToMaturity/priceBasisSource").asString()).isEqualTo("SOURCE");
    assertThat(dirty.at("/yieldToMaturity/cleanPrice").toString()).isEqualTo("101.2500");
    JsonNode versionOne = details(HIGH);
    assertThat(versionOne.at("/yieldToMaturity/priceBasis").isNull()).isTrue();
    assertThat(versionOne.at("/yieldToMaturity/priceBasisSource").isNull()).isTrue();
    JsonNode none = details(NONE);
    assertThat(none.at("/yieldToMaturity/priceBasis").isNull()).isTrue();
    assertThat(none.at("/yieldToMaturity/priceBasisSource").isNull()).isTrue();
    for (String isin : List.of(DIRTY, HIGH, NONE)) {
      MockHttpServletResponse response = send(get(URI.create("/v1/screener/bonds/" + isin)));
      assertThat(
              ReadOpenApi.violations(
                  "/v1/screener/bonds/{isin}",
                  200,
                  String.valueOf(response.getContentType()),
                  response.getContentAsString()))
          .as(isin)
          .isEmpty();
    }
  }

  /**
   * Test case I-SCR-24 (decision 0036): bonds too close to maturity are in no list page, count or
   * position, and their details stay readable.
   */
  @Test
  void leavesBondsTooCloseToMaturityOutOfTheListAndItsCountsButKeepsTheirDetails()
      throws Exception {
    List<String> shown = new ArrayList<>();
    for (int index = 10; index < 61; index++) {
      shown.add(isin('Y', index));
      yieldBond(shown.getLast(), "0.%03d000000000".formatted(index), null);
    }
    // Lower ISINs and higher stored values than every shown bond, so any sort could reach them
    yieldBond(TOO_CLOSE, "0.900000000000", "TOO_CLOSE_TO_MATURITY");
    String matured = isin('W', 1);
    security(matured, "YIELD ISSUER " + matured, "8", asOf().minusDays(1), null, null, null);
    traded(matured);
    record(matured, asOf().minusDays(1), "0.900000000000", "TOO_CLOSE_TO_MATURITY");

    // Only the sort puts the bond without a yield, the highest ISIN listed, last in both orders
    security(NONE, "YIELD ISSUER " + NONE, "8", asOf().plusYears(3), null, null, null);
    traded(NONE);

    List<String> ascending = new ArrayList<>(shown);
    ascending.add(NONE);
    List<String> descending = new ArrayList<>(shown.reversed());
    descending.add(NONE);
    assertThat(walk("sort=ytm&order=asc")).containsExactlyElementsOf(ascending);
    assertThat(walk("sort=ytm&order=desc")).containsExactlyElementsOf(descending);
    for (String list : List.of("", "includeMatured=true", "q=yield")) {
      assertThat(walk(list)).as(list).containsExactlyInAnyOrderElementsOf(ascending);
    }
    assertThat(isins(bonds("q=" + TOO_CLOSE))).isEmpty();
    assertThat(bonds("groupBy=issuer&q=" + TOO_CLOSE).get("groups")).isEmpty();
    assertThat(facets("includeMatured=true").at("/totals/matching").asInt()).isEqualTo(52);
    assertThat(facets("includeMatured=true").at("/totals/issuers").asInt()).isEqualTo(52);
    JsonNode placed = json("/v1/screener/bonds/" + shown.getFirst() + "/position?sort=ytm");
    assertThat(placed.get("total").asInt()).isEqualTo(52);
    assertThat(placed.get("position").asInt()).isEqualTo(51);
    JsonNode excluded = json("/v1/screener/bonds/" + TOO_CLOSE + "/position");
    assertThat(excluded.get("total").asInt()).isEqualTo(52);
    assertThat(excluded.get("position").isNull()).isTrue();
    assertThat(details(TOO_CLOSE).at("/yieldToMaturity/reason").asString())
        .isEqualTo("TOO_CLOSE_TO_MATURITY");

    assertHolds("/v1/screener/bonds", "/v1/screener/bonds?sort=ytm");
    assertHolds("/v1/screener/facets", "/v1/screener/facets");
    assertHolds(
        "/v1/screener/bonds/{isin}/position", "/v1/screener/bonds/" + TOO_CLOSE + "/position");
  }

  /** Returns the ISINs of both pages, having read the second twice with the same result. */
  private List<String> walk(String list) throws Exception {
    JsonNode first = bonds(list);
    String next = list + "&pageToken=" + first.get("nextToken").asString();
    JsonNode second = bonds(next);

    assertThat(isins(first)).as(list).hasSize(50);
    assertThat(second.get("nextToken").isNull()).as(list).isTrue();
    assertThat(isins(bonds(next))).as(list).isEqualTo(isins(second));
    List<String> walked = new ArrayList<>(isins(first));
    walked.addAll(isins(second));
    return walked;
  }

  private JsonNode json(String path) throws Exception {
    return JSON.readTree(send(get(URI.create(path))).getContentAsString());
  }

  private void assertHolds(String template, String path) throws Exception {
    MockHttpServletResponse response = send(get(URI.create(path)));
    assertThat(response.getStatus()).as(path).isEqualTo(200);
    assertThat(
            ReadOpenApi.violations(
                template,
                200,
                String.valueOf(response.getContentType()),
                response.getContentAsString()))
        .as(path)
        .isEmpty();
  }

  /** Test case I-READ-22: the details of an unproven price basis send the words and no value. */
  @Test
  void detailsOfARecordWithAnUnknownPriceBasisSayWhyAndSendNoValue() throws Exception {
    yieldBond(TOO_CLOSE, "0.005900000000", "PRICE_BASIS_UNKNOWN");

    JsonNode details = details(TOO_CLOSE);

    assertThat(details.at("/yieldToMaturity/reason").asString()).isEqualTo("PRICE_BASIS_UNKNOWN");
    assertThat(details.at("/yieldToMaturity/xirr/value").isNull()).isTrue();
    assertThat(details.at("/yieldToMaturity/xirr/percent").isNull()).isTrue();
    assertThat(details.at("/bond/noYieldReason").asString())
        .isEqualTo(
            "We cannot tell whether this price includes the interest built up since the last"
                + " payment. The two readings give very different yields, so we show neither.");
    assertThat(isins(bonds("q=" + TOO_CLOSE))).containsExactly(TOO_CLOSE);
    assertHolds("/v1/screener/bonds/{isin}", "/v1/screener/bonds/" + TOO_CLOSE);
  }

  /** Test case I-READ-14: the details of a record too close to maturity send no value. */
  @Test
  void detailsOfARecordTooCloseToMaturitySendTheReasonAndNoValue() throws Exception {
    yieldBond(TOO_CLOSE, "0.332600000000", "TOO_CLOSE_TO_MATURITY");
    jdbc.sql(
            "UPDATE securities_data.security_yields SET"
                + " street_yield_reason = 'TOO_CLOSE_TO_MATURITY',"
                + " vwap_yield_reason = 'TOO_CLOSE_TO_MATURITY'")
        .update();

    MockHttpServletResponse response = send(get(URI.create("/v1/screener/bonds/" + TOO_CLOSE)));
    JsonNode yield = JSON.readTree(response.getContentAsString()).get("yieldToMaturity");

    assertThat(yield.get("status").asString()).isEqualTo("UNAVAILABLE");
    assertThat(yield.get("reason").asString()).isEqualTo("TOO_CLOSE_TO_MATURITY");
    for (String figure : List.of("xirr", "streetYield", "vwapYield")) {
      assertThat(yield.at("/" + figure + "/reason").asString()).isEqualTo("TOO_CLOSE_TO_MATURITY");
      assertThat(yield.at("/" + figure + "/value").isNull()).as(figure).isTrue();
      assertThat(yield.at("/" + figure + "/percent").isNull()).as(figure).isTrue();
    }
    assertThat(
            ReadOpenApi.violations(
                "/v1/screener/bonds/{isin}",
                200,
                String.valueOf(response.getContentType()),
                response.getContentAsString()))
        .isEmpty();
  }

  /**
   * Test cases I-SCR-30 and I-READ-20 (decision 0038): the note, the labelled rows and totals read
   * from PostgreSQL, and one unreadable stored value, all holding to the read OpenAPI.
   */
  @Test
  void servesStoredScheduleRepairsAndSurvivesAnUnreadableOne() throws Exception {
    LocalDate coupon = asOf().plusYears(1);
    for (String isin : List.of(HIGH, LOW, NONE)) {
      yieldBond(isin, "0.090000000000", null);
      scheduled(isin, "Interest", coupon, "73.80");
    }
    repair(
        HIGH,
        "{\"frequency\":1,\"adjustments\":[{\"dueDate\":\""
            + coupon
            + "\",\"code\":\"FINAL_COUPON_PRORATED\",\"published\":\"73.80\","
            + "\"coupon\":\"3.63\",\"recordDate\":null,\"periodStart\":null,\"days\":18,"
            + "\"rate\":\"7.38\"}]}");
    repair(
        LOW,
        "{\"frequency\":2,\"mismatch\":{\"code\":\"PAYMENT_DATES\",\"dueDate\":\""
            + coupon
            + "\",\"published\":null,\"expected\":null}}");
    repair(NONE, "{\"frequency\":7}");
    jdbc.sql(
            "UPDATE securities_data.security_yields SET xirr = NULL,"
                + " xirr_reason = 'SCHEDULE_DIFFERS_FROM_TERMS' WHERE isin = :isin")
        .param("isin", LOW)
        .update();

    JsonNode page = bonds("sort=ytm");

    // The two without a yield keep ISIN order after the repaired bond
    assertThat(isins(page)).containsExactly(HIGH, NONE, LOW);
    assertThat(page.at("/items/0/scheduleNote/title").asString()).isEqualTo("Schedule repaired");
    assertThat(page.at("/items/1/scheduleNote").isNull()).isTrue();
    assertThat(page.at("/items/1/ytm/reason").asString()).isEqualTo("CALCULATION_ERROR");
    assertThat(page.at("/items/2/scheduleNote/status").asString()).isEqualTo("MISMATCH");
    assertThat(page.at("/items/2/ytm/reason").asString()).isEqualTo("SCHEDULE_DIFFERS_FROM_TERMS");
    JsonNode repaired = details(HIGH);
    assertThat(repaired.at("/bond/scheduleNote/status").asString()).isEqualTo("REPAIRED");
    assertThat(repaired.at("/cashFlows/payments/0/repair/type").asString()).isEqualTo("CORRECTED");
    assertThat(repaired.at("/cashFlows/payments/0/repair/publishedInterest").toString())
        .isEqualTo("73.80");
    assertThat(repaired.at("/cashFlows/totalPerBond/total").toString()).isEqualTo("3.63");
    JsonNode unreadable = details(NONE);
    assertThat(unreadable.at("/bond/scheduleNote").isNull()).isTrue();
    assertThat(unreadable.at("/cashFlows/payments/0/repair").isNull()).isTrue();
    assertThat(unreadable.at("/cashFlows/totalPerBond/total").toString()).isEqualTo("73.80");
    assertThat(unreadable.at("/yieldToMaturity/reason").asString()).isEqualTo("CALCULATION_ERROR");
    assertHolds("/v1/screener/bonds", "/v1/screener/bonds?sort=ytm");
    for (String isin : List.of(HIGH, LOW, NONE)) {
      assertHolds("/v1/screener/bonds/{isin}", "/v1/screener/bonds/" + isin);
    }
  }

  /**
   * I-YLD-31: a stored derived repayment, written here by hand as nothing writes one yet, gives the
   * list its note and the details their rows, under the read OpenAPI.
   */
  @Test
  void servesStoredDerivedRepayments() throws Exception {
    LocalDate last = asOf().plusYears(1);
    for (String isin : List.of(HIGH, LOW)) {
      yieldBond(isin, "0.090000000000", null);
    }
    scheduled(HIGH, "Interest", last, "73.80");
    scheduled(LOW, "Interest", last, "1073.80");
    repair(
        HIGH,
        "{\"frequency\":1,\"repayment\":{\"dueDate\":\""
            + last
            + "\",\"code\":\"PRINCIPAL_AT_MATURITY\",\"principal\":\"1000\","
            + "\"published\":null,\"rate\":\"7.38\"}}");
    repair(
        LOW,
        "{\"frequency\":1,\"repayment\":{\"dueDate\":\""
            + last
            + "\",\"code\":\"PRINCIPAL_IN_INTEREST\",\"principal\":\"1000\","
            + "\"published\":\"1073.80\",\"rate\":\"7.38\"}}");

    JsonNode page = bonds("sort=ytm");

    assertThat(page.at("/items/0/scheduleNote/status").asString()).isEqualTo("REPAIRED");
    assertThat(page.at("/items/0/scheduleNote/title").asString()).isEqualTo("Repayment worked out");
    JsonNode matured = details(HIGH);
    assertThat(matured.at("/cashFlows/payments/1/repair/type").asString()).isEqualTo("ADDED");
    assertThat(matured.at("/cashFlows/payments/1/repair/publishedInterest").isNull()).isTrue();
    assertThat(matured.at("/cashFlows/totalPerBond/total").toString()).isEqualTo("1073.80");
    JsonNode inside = details(LOW);
    assertThat(inside.at("/cashFlows/payments/0/repair/type").asString()).isEqualTo("CORRECTED");
    assertThat(inside.at("/cashFlows/payments/0/repair/publishedInterest").toString())
        .isEqualTo("1073.80");
    assertThat(inside.at("/cashFlows/payments/0/perBond/principal").toString()).isEqualTo("1000");
    assertThat(inside.at("/cashFlows/payments/0/perBond/interest").toString()).isEqualTo("73.80");
    assertHolds("/v1/screener/bonds", "/v1/screener/bonds?sort=ytm");
    for (String isin : List.of(HIGH, LOW)) {
      assertHolds("/v1/screener/bonds/{isin}", "/v1/screener/bonds/" + isin);
    }
  }

  private void repair(String isin, String json) {
    jdbc.sql(
            "UPDATE securities_data.security_yields SET schedule_repair = CAST(:json AS jsonb)"
                + " WHERE isin = :isin")
        .param("json", json)
        .param("isin", isin)
        .update();
  }

  private void scheduled(String isin, String eventType, LocalDate dueDate, String amount) {
    jdbc.sql(
            "INSERT INTO securities_data.security_cash_flows (isin, source_category, event_type,"
                + " due_date, amount_payable, id, source_request_id, source_file, source_location,"
                + " first_recorded_at) VALUES (:isin, 'SCHEDULE', :eventType, :dueDate,"
                + " CAST(:amount AS NUMERIC), gen_random_uuid(), gen_random_uuid(), 'a.json',"
                + " '$.s', now())")
        .param("isin", isin)
        .param("eventType", eventType)
        .param("dueDate", dueDate)
        .param("amount", amount)
        .update();
  }

  private void yieldBond(String isin, String xirr, @Nullable String reason) {
    security(isin, "YIELD ISSUER " + isin, "8", asOf().plusYears(3), null, null, null);
    traded(isin);
    record(isin, asOf().minusDays(1), xirr, reason);
  }

  private void basisRecord(String isin, int version, String basis, String source) {
    jdbc.sql("DELETE FROM securities_data.security_yields WHERE isin = :isin")
        .param("isin", isin)
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, accrued_interest, dirty_price, vwap_price, street_yield_compounding,
               xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield,
               vwap_yield_reason, computed_at, price_basis, price_basis_source)
            VALUES (:isin, :tradeDate, 'BSE', :version, :settlement, 101.2500, -1.50, 99.7500,
                    100.00, 'HALF_YEARLY', 0.090000000000, NULL, 0.090000000000, NULL,
                    0.085000000000, NULL, TIMESTAMPTZ '2026-06-15 12:00:00+00', :basis, :source)
            """)
        .param("isin", isin)
        .param("tradeDate", asOf().minusDays(1))
        .param("settlement", asOf())
        .param("version", version)
        .param("basis", basis)
        .param("source", source)
        .update();
  }

  private JsonNode details(String isin) throws Exception {
    return JSON.readTree(send(get(URI.create("/v1/screener/bonds/" + isin))).getContentAsString());
  }

  /** Four bonds on the day before the as-of date: two shown yields, one out of range, none. */
  private void seed() {
    for (String isin : List.of(HIGH, TIE_FIRST, TIE_SECOND, LOW, OUT_OF_RANGE, NONE)) {
      security(isin, "YIELD ISSUER " + isin, "8", asOf().plusYears(3), null, null, null);
      traded(isin);
    }
    security(EARLIER, "YIELD ISSUER " + EARLIER, "8", asOf().plusYears(3), null, null, null);
    summary(EARLIER, asOf().minusDays(3), "BSE", null);
    record(HIGH, asOf().minusDays(1), "0.091234567890", null);
    record(TIE_FIRST, asOf().minusDays(1), "0.080000000000", null);
    record(TIE_SECOND, asOf().minusDays(1), "0.080000000000", null);
    record(LOW, asOf().minusDays(1), "0.070000000000", null);
    record(EARLIER, asOf().minusDays(3), "0.050000000000", null);
    record(OUT_OF_RANGE, asOf().minusDays(1), "0.600000000000", "OUT_OF_RANGE");
  }

  private void record(String isin, LocalDate tradeDate, String xirr, @Nullable String reason) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, accrued_interest, dirty_price, vwap_price, street_yield_compounding,
               xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield,
               vwap_yield_reason, computed_at)
            VALUES (:isin, :tradeDate, 'BSE', 1, :settlement, 101.2500, -1.50, 99.7500, 100.00,
                    'HALF_YEARLY', CAST(:xirr AS NUMERIC), :reason, 0.090000000000, NULL,
                    0.085000000000, NULL, TIMESTAMPTZ '2026-06-15 12:00:00+00')
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("settlement", asOf())
        .param("xirr", xirr)
        .param("reason", reason)
        .update();
  }
}
