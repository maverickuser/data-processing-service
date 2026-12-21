package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.review.adapter.web.ReadOpenApi;
import java.net.URI;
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

  private static final String HIGH = isin('Y', 1);
  private static final String LOW = isin('Y', 2);
  private static final String OUT_OF_RANGE = isin('Y', 3);
  private static final String NONE = isin('Y', 4);

  @Test
  void yieldsAreServedOnTheListAndTheDetailsAndSortedWithUnavailableLast() throws Exception {
    seed();

    JsonNode page = bonds("sort=ytm");
    assertThat(isins(page)).containsExactly(HIGH, LOW, OUT_OF_RANGE, NONE);
    assertThat(page.at("/items/0/ytm/value").toString()).isEqualTo("0.091234567890");
    assertThat(page.at("/items/0/ytm/percent").toString()).isEqualTo("9.12");
    assertThat(page.at("/items/0/ytm/reason").isNull()).isTrue();
    assertThat(page.at("/items/2/ytm/value").isNull()).isTrue();
    assertThat(page.at("/items/2/ytm/percent").isNull()).isTrue();
    assertThat(page.at("/items/2/ytm/reason").asString()).isEqualTo("OUT_OF_RANGE");
    assertThat(page.at("/items/3/ytm/reason").asString()).isEqualTo("NOT_YET_COMPUTED");
    assertThat(isins(bonds("sort=ytm&order=asc"))).containsExactly(LOW, HIGH, OUT_OF_RANGE, NONE);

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

  private JsonNode details(String isin) throws Exception {
    return JSON.readTree(send(get(URI.create("/v1/screener/bonds/" + isin))).getContentAsString());
  }

  /** Four bonds on the day before the as-of date: two shown yields, one out of range, none. */
  private void seed() {
    for (String isin : List.of(HIGH, LOW, OUT_OF_RANGE, NONE)) {
      security(isin, "YIELD ISSUER " + isin, "8", asOf().plusYears(3), null, null, null);
      traded(isin);
    }
    record(HIGH, "0.091234567890", null);
    record(LOW, "0.070000000000", null);
    record(OUT_OF_RANGE, "0.600000000000", "OUT_OF_RANGE");
  }

  private void record(String isin, String xirr, @Nullable String reason) {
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
        .param("tradeDate", asOf().minusDays(1))
        .param("settlement", asOf())
        .param("xirr", xirr)
        .param("reason", reason)
        .update();
  }
}
