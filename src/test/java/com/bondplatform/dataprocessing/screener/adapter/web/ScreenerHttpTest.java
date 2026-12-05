package com.bondplatform.dataprocessing.screener.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.shared.adapter.web.SecurityHeadersFilter;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of the screener route tests: the application with the read routes, the origin filter in
 * front of the controller, PostgreSQL seeded per test, and a movable clock. Every test starts a day
 * after the previous one, so the environment's copy is past its hour and the first request loads
 * the test's own rows; dates are seeded relative to {@link #asOf()}.
 */
@Import(ScreenerHttpTest.MovableClockConfiguration.class)
abstract class ScreenerHttpTest extends PostgresIntegrationTest {

  /** The test-only value in the test application.yaml. */
  static final String ORIGIN_SECRET = "test-origin-value-not-used-in-any-deployment";

  static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  @Autowired private WebApplicationContext context;
  @Autowired private MovableClock clock;
  @Autowired private SecurityHeadersFilter securityHeaders;
  @Autowired private ScreenerOriginFilter originFilter;

  private MockMvc http;

  @BeforeEach
  void startTheNextDay() {
    clock.advance(Duration.ofDays(1));
    http =
        MockMvcBuilders.webAppContextSetup(context)
            .addFilters(securityHeaders, originFilter)
            .build();
  }

  /** The as-of date the next copy is loaded with: the clock's date in IST. */
  LocalDate asOf() {
    return LocalDate.ofInstant(clock.instant(), IST);
  }

  /** Moves the clock on, so the next request finds the copy past its hour. */
  void advance(Duration duration) {
    clock.advance(duration);
  }

  /** Sends a request with the accepted origin header. */
  MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
    return http.perform(request.header(ScreenerOriginFilter.HEADER, ORIGIN_SECRET))
        .andReturn()
        .getResponse();
  }

  /** Sends a request as it is, with no origin header added. */
  MockHttpServletResponse sendAsIs(MockHttpServletRequestBuilder request) throws Exception {
    return http.perform(request).andReturn().getResponse();
  }

  /**
   * Returns the body of a {@code 200} of {@code /v1/screener/bonds}, checking its caching. The
   * query is sent as written, already percent-encoded.
   */
  JsonNode bonds(String query) throws Exception {
    return ok(send(get(URI.create("/v1/screener/bonds?" + query))));
  }

  /** Returns the body of a {@code 200} of {@code /v1/screener/facets}, checking its caching. */
  JsonNode facets(String query) throws Exception {
    return ok(send(get(URI.create("/v1/screener/facets?" + query))));
  }

  /** Returns the ISINs of a bond page's items, in order. */
  static List<String> isins(JsonNode page) {
    List<String> isins = new ArrayList<>();
    page.get("items").forEach(item -> isins.add(item.get("isin").asString()));
    return isins;
  }

  /** Checks a problem's status, {@code no-store} and absent CORS header; returns its body. */
  static JsonNode problem(MockHttpServletResponse response, int status) throws Exception {
    assertThat(response.getStatus()).isEqualTo(status);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    assertNoCorsHeader(response);
    return JSON.readTree(response.getContentAsString());
  }

  static void assertNoCorsHeader(MockHttpServletResponse response) {
    assertThat(response.getHeaderNames())
        .noneMatch(name -> name.toLowerCase(Locale.ROOT).startsWith("access-control"));
  }

  private static JsonNode ok(MockHttpServletResponse response) throws Exception {
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    assertThat(response.getHeaders("Cache-Control")).containsExactly("public, max-age=60");
    assertNoCorsHeader(response);
    return JSON.readTree(response.getContentAsString());
  }

  /** Inserts a security with the screener's source columns; nulls are stored as null. */
  void security(
      String isin,
      @Nullable String issuerName,
      @Nullable String coupon,
      @Nullable LocalDate redemptionDate,
      @Nullable String ownershipType,
      @Nullable String collateralStatus,
      @Nullable String seniority) {
    jdbc.sql(
            """
            INSERT INTO securities_data.securities
              (isin, issuer_name, coupon_rate_value, coupon_rate_unit, redemption_date,
               issuer_ownership_type, collateral_status, seniority_repayment, field_sources,
               created_at, updated_at)
            VALUES (:isin, :issuer, CAST(:coupon AS NUMERIC), :unit, :redemption, :ownership,
                    :collateral, :seniority,
                    '{"issuerName": {"sourceFile": "s3://data-fetch-service-artifacts/nsdl/a.json",
                      "sourceUrl": "https://www.nsdl.co.in/source"}}',
                    now(), now())
            """)
        .param("isin", isin)
        .param("issuer", issuerName)
        .param("coupon", coupon)
        .param("unit", coupon == null ? null : "PERCENT")
        .param("redemption", redemptionDate)
        .param("ownership", ownershipType)
        .param("collateral", collateralStatus)
        .param("seniority", seniority)
        .update();
  }

  /** Inserts a security with only an issuer name and a coupon. */
  void security(String isin, @Nullable String issuerName, @Nullable String coupon) {
    security(isin, issuerName, coupon, null, null, null, null);
  }

  /** Inserts a daily market summary of an exchange, priced 101.2500 for face value 1000. */
  void summary(String isin, LocalDate tradeDate, String exchange, @Nullable Long volume) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, security_code, close_price, traded_volume,
               face_value, source_request_id, source_file, source_location, created_at,
               updated_at)
            VALUES (:isin, :tradeDate, :exchange, '974000', 101.2500, :volume, 1000, :request,
                    's3://data-fetch-service-artifacts/runs/BSE_fgroup.csv', '1', now(), now())
            """)
        .param("isin", isin)
        .param("tradeDate", tradeDate)
        .param("exchange", exchange)
        .param("volume", volume)
        .param("request", UUID.randomUUID())
        .update();
  }

  /** Inserts a BSE summary without volume on the day before the as-of date. */
  void traded(String isin) {
    summary(isin, asOf().minusDays(1), "BSE", null);
  }

  /** Inserts an agency's current rating, dated the day before the as-of date. */
  void rating(String isin, String agency, String text) {
    jdbc.sql(
            """
            INSERT INTO securities_data.security_ratings
              (id, isin, source_category, rating_agency_name, rating, rating_date,
               source_request_id, source_file, source_location, first_recorded_at)
            VALUES (:id, :isin, 'CURRENT', :agency, :rating, :ratingDate, :request, 'a.json',
                    '$.r', now())
            """)
        .param("id", UUID.randomUUID())
        .param("isin", isin)
        .param("agency", agency)
        .param("rating", text)
        .param("ratingDate", asOf().minusDays(1))
        .param("request", UUID.randomUUID())
        .update();
  }

  /** Inserts interest cash flows due on the dates. */
  void interest(String isin, LocalDate... dueDates) {
    for (LocalDate dueDate : dueDates) {
      jdbc.sql(
              """
              INSERT INTO securities_data.security_cash_flows
                (id, isin, source_category, event_type, due_date, amount_payable,
                 source_request_id, source_file, source_location, first_recorded_at)
              VALUES (:id, :isin, 'INTEREST', 'Interest', :dueDate, 100, :request, 'a.json',
                      '$.c', now())
              """)
          .param("id", UUID.randomUUID())
          .param("isin", isin)
          .param("dueDate", dueDate)
          .param("request", UUID.randomUUID())
          .update();
    }
  }

  /** An ISIN made of a letter and a number, such as {@code INE00000A012}. */
  static String isin(char letter, int number) {
    return "INE" + String.format(Locale.ROOT, "%05d", number) + letter + "012";
  }

  /** A clock the tests move forward; it never goes back, so a held copy never looks younger. */
  static final class MovableClock extends Clock {

    private Instant now = Instant.parse("2026-06-15T06:00:00Z");

    synchronized void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public synchronized Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      throw new UnsupportedOperationException("The test clock has one zone");
    }
  }

  /** Puts the movable clock in front of the system clock for the whole context. */
  @TestConfiguration(proxyBeanMethods = false)
  static class MovableClockConfiguration {

    @Bean
    @Primary
    MovableClock movableClock() {
      return new MovableClock();
    }
  }
}
