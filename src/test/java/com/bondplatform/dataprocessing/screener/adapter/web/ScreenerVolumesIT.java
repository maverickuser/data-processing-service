package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.review.adapter.web.ReadOpenApi;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * I-READ-23 (LLD section 20.13, decision 0045): the volume route sends the trading chart of stored
 * trades and yields as the read OpenAPI documents it, and never the number of a hidden yield.
 */
class ScreenerVolumesIT extends ScreenerHttpTest {

  private static final String VOLUMES = "/v1/screener/bonds/{isin}/volumes";
  private static final String BOND = isin('V', 1);

  /** The design's estimate of the largest daily answer (HLD section 6, Performance). */
  private static final int LARGEST_ANSWER_BYTES = 140 * 1024;

  @Test
  void bondAnswerCarriesItsPricesAndYieldsAndNoNumberOfHiddenYield() throws Exception {
    security(BOND, "CHART ISSUER", "8.75");
    LocalDate shown = asOf().minusDays(3);
    LocalDate idle = asOf().minusDays(2);
    LocalDate hidden = asOf().minusDays(1);
    summary(BOND, shown, "BSE", 10L);
    summary(BOND, idle, "BSE", 0L);
    summary(BOND, hidden, "BSE", 50L);
    storedYield(shown, 7, "0.081234567890", null, "CLEAN", "DEFAULT");
    storedYield(hidden, 7, "0.777777777777", "OUT_OF_RANGE", "DIRTY", "INFERRED");

    String body = volumes(BOND, "?minUnits=20");

    JsonNode chart = JSON.readTree(body).get("chart");
    assertThat(chart.get("days")).hasSize(3);
    assertThat(chart.at("/days/0/closePrice").decimalValue()).isEqualByComparingTo("101.25");
    assertThat(chart.at("/days/0/ytm/percent").decimalValue()).isEqualByComparingTo("8.12");
    assertThat(chart.at("/days/0/outsideRange").asBoolean()).isTrue();
    assertThat(chart.at("/days/1/ytm").isNull()).isTrue();
    assertThat(chart.at("/days/1/closePrice").isNull()).isTrue();
    assertThat(chart.at("/days/2/ytm/percent").isNull()).isTrue();
    assertThat(chart.at("/days/2/ytm/reason").asString()).isEqualTo("OUT_OF_RANGE");
    assertThat(chart.at("/tiles/ytm/percent").isNull()).isTrue();
    assertThat(chart.at("/tiles/ytm/reason").asString()).isEqualTo("OUT_OF_RANGE");
    assertThat(chart.at("/yield/segments")).hasSize(1);
    assertThat(chart.at("/price/segments")).hasSize(2);
    assertThat(chart.get("priceBasis").asString()).isEqualTo("DIRTY");
    assertThat(chart.get("priceBasisSource").asString()).isEqualTo("INFERRED");
    assertThat(chart.at("/sizeFilter/inRange").asInt()).isEqualTo(1);
    // The hidden yield as stored or as a percentage
    assertThat(body).doesNotContain("77.7").doesNotContain("0.77");
  }

  @Test
  void newestRecordOfCalculationVersionOneSendsNoPriceBasis() throws Exception {
    security(BOND, "CHART ISSUER", "8.75");
    LocalDate older = asOf().minusDays(2);
    LocalDate newest = asOf().minusDays(1);
    summary(BOND, older, "BSE", 10L);
    summary(BOND, newest, "BSE", 10L);
    storedYield(older, 7, "0.081234567890", null, "CLEAN", "DEFAULT");
    // A version 1 upsert after a rollback leaves the basis of the version it replaced
    storedYield(newest, 1, "0.081234567890", null, "DIRTY", "INFERRED");

    JsonNode chart = JSON.readTree(volumes(BOND, "")).get("chart");

    assertThat(chart.get("priceBasis").isNull()).isTrue();
    assertThat(chart.get("priceBasisSource").isNull()).isTrue();
    assertThat(chart.at("/tiles/ytm/changeBps").asInt()).isZero();
  }

  @Test
  void bondWithoutTradeSendsItsMarketDaysAndNullInsteadOfFigures() throws Exception {
    security(BOND, "CHART ISSUER", "8.75");
    summary(BOND, asOf().minusDays(2), "BSE", 0L);
    summary(BOND, asOf().minusDays(1), "BSE", 0L);

    JsonNode chart = JSON.readTree(volumes(BOND, "")).get("chart");

    assertThat(chart.get("days")).hasSize(2);
    assertThat(chart.at("/volume/cap").isNull()).isTrue();
    assertThat(chart.at("/volume/typical").isNull()).isTrue();
    assertThat(chart.at("/tiles/bondsTraded/typical").isNull()).isTrue();
    assertThat(chart.at("/tiles/daysTraded/traded").asInt()).isZero();
    assertThat(chart.at("/tiles/daysTraded/lastTradedDay").isNull()).isTrue();
    assertThat(chart.at("/tiles/lastPrice").isNull()).isTrue();
    assertThat(chart.at("/tiles/ytm").isNull()).isTrue();
    assertThat(chart.get("price").isNull()).isTrue();
    assertThat(chart.get("yield").isNull()).isTrue();
    assertThat(chart.get("priceBasis").isNull()).isTrue();
  }

  @Test
  void issuerAnswerHasNoPriceOrYieldAndWeekAnswerHasNoChart() throws Exception {
    security(BOND, "CHART ISSUER", "8.75");
    security(isin('V', 2), "CHART ISSUER", "9.00");
    summary(BOND, asOf().minusDays(1), "BSE", 10L);
    summary(isin('V', 2), asOf().minusDays(1), "BSE", 5L);
    storedYield(asOf().minusDays(1), 7, "0.081234567890", null, "CLEAN", "DEFAULT");

    JsonNode issuer = JSON.readTree(volumes(BOND, "?scope=ISSUER")).get("chart");
    JsonNode week = JSON.readTree(volumes(BOND, "?bucket=WEEK"));

    assertThat(issuer.at("/tiles/bondsTraded/total").asInt()).isEqualTo(15);
    assertThat(issuer.at("/days/0/closePrice").isNull()).isTrue();
    assertThat(issuer.at("/days/0/ytm").isNull()).isTrue();
    assertThat(issuer.get("price").isNull()).isTrue();
    assertThat(issuer.get("yield").isNull()).isTrue();
    assertThat(week.has("chart")).isTrue();
    assertThat(week.get("chart").isNull()).isTrue();
  }

  @Test
  void twelveMonthsOfDailyTradesStayWithinTheEstimatedSize() throws Exception {
    security(BOND, "CHART ISSUER", "8.75");
    tradedEveryWeekdayOfTwelveMonths();

    String body = volumes(BOND, "?period=12M&minUnits=1000&maxUnits=3000");

    assertThat(JSON.readTree(body).at("/chart/days").size()).isBetween(250, 262);
    assertThat(body.getBytes(StandardCharsets.UTF_8)).hasSizeLessThan(LARGEST_ANSWER_BYTES);
  }

  /** Returns the body of a {@code 200} of the route that holds to the read OpenAPI. */
  private String volumes(String isin, String query) throws Exception {
    MockHttpServletResponse response =
        send(get(URI.create("/v1/screener/bonds/" + isin + "/volumes" + query)));
    String body = response.getContentAsString();
    assertThat(response.getStatus()).as(body).isEqualTo(200);
    assertThat(
            ReadOpenApi.violations(
                VOLUMES, 200, Objects.requireNonNull(response.getContentType()), body))
        .isEmpty();
    return body;
  }

  private void storedYield(
      LocalDate tradeDate,
      int calculationVersion,
      String xirr,
      @Nullable String reason,
      @Nullable String basis,
      @Nullable String basisSource) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, xirr, xirr_reason, street_yield_reason, vwap_yield_reason,
               price_basis, price_basis_source, computed_at)
            VALUES (:isin, :tradeDate, 'BSE', :version, :tradeDate, 101.25,
                    CAST(:xirr AS NUMERIC), :reason, 'NO_PRICE', 'NO_PRICE', :basis, :basisSource,
                    now())
            """)
        .param("isin", BOND)
        .param("tradeDate", tradeDate)
        .param("version", calculationVersion)
        .param("xirr", xirr)
        .param("reason", reason)
        .param("basis", basis)
        .param("basisSource", basisSource)
        .update();
  }

  /** Every weekday has units, a price, trades, turnover and a shown yield, the largest answer. */
  private void tradedEveryWeekdayOfTwelveMonths() {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, close_price, traded_volume, number_of_trades,
               turnover, face_value, source_request_id, source_file, source_location,
               created_at, updated_at)
            SELECT :isin, d::date, 'BSE', 980 + extract(doy FROM d)::int % 40 + 0.1234,
                   1000000 + extract(doy FROM d)::int * 7919, 100 + extract(doy FROM d)::int,
                   1234567890.12 + extract(doy FROM d)::int, 1000, :request, 'a.csv', '1',
                   now(), now()
            FROM generate_series(CAST(:last AS date) - 400, CAST(:last AS date),
                                 INTERVAL '1 day') d
            WHERE extract(isodow FROM d) < 6
            """)
        .param("isin", BOND)
        .param("last", asOf().minusDays(1))
        .param("request", UUID.randomUUID())
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_yields
              (isin, trade_date, exchange_name, calculation_version, settlement_date,
               clean_price, xirr, street_yield_reason, vwap_yield_reason, price_basis,
               price_basis_source, computed_at)
            SELECT isin, trade_date, exchange_name, 7, trade_date, close_price,
                   round(0.1 + extract(doy FROM trade_date)::int / 10000.0, 12), 'NO_PRICE',
                   'NO_PRICE', 'CLEAN', 'DEFAULT', now()
            FROM securities_data.security_daily_market_summaries
            """)
        .update();
  }
}
