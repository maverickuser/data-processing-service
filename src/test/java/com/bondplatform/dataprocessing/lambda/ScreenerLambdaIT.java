package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import com.amazonaws.serverless.proxy.spring.SpringBootLambdaContainerHandler;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyHolder;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyUnavailableException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.web.context.support.WebApplicationContextUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test cases I-SCR-14 and I-OPS-05 for the read function's screener (LLD sections 20.9, 20.10 and
 * 23.8), through the real entry point: {@link ReadApiHandler} starts its own application context as
 * it does in Lambda, logs in to PostgreSQL as {@code processing_reader}, and accepts two origin
 * secrets. A movable clock is the context's clock, so the copy's hour can pass.
 *
 * <p>The methods run in order over one environment: starting it loads nothing and opens no
 * connection; refused requests touch no database; either secret is served with one {@code
 * Cache-Control}; the warm-up loads a stale copy and then reports a fresh one; and with the
 * database refusing logins, a stale copy is a {@code 503}. Each step checks its log lines and its
 * embedded metric format lines.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ScreenerLambdaIT extends PostgresIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String WARM_UP = "{\"screenerWarmUp\": true}";
  private static final String ORIGIN_HEADER = "x-screener-origin-secret";
  private static final String SECRET_A = "screener-lambda-it-origin-value-one-0001";
  private static final String SECRET_B = "screener-lambda-it-origin-value-two-0002";
  private static final String APPLICATION_NAME = "screener-lambda-it";
  private static final String PASSWORD = "screener-lambda-it-reader";
  private static final String ISIN = "INE831R08076";
  private static final String ISSUER = "ZQXISSUER HOUSING FINANCE LIMITED";
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static final Map<String, String> PROPERTIES =
      Map.of(
          "spring.main.sources",
          ScreenerLambdaIT.MovableClockConfiguration.class.getName(),
          "spring.datasource.username",
          "processing_reader",
          "spring.datasource.password",
          PASSWORD,
          "spring.datasource.hikari.data-source-properties.ApplicationName",
          APPLICATION_NAME,
          "spring.datasource.hikari.connection-timeout",
          "1000",
          "data-processing.screener.origin-secrets",
          SECRET_A + "," + SECRET_B);

  private static @Nullable ReadApiHandler handler;

  @Autowired private Environment environment;

  @BeforeEach
  void letTheReaderLogIn() {
    jdbc.sql("ALTER ROLE processing_reader LOGIN PASSWORD '" + PASSWORD + "'").update();
  }

  /** Closes the context the handler started and forgets every setting given to it. */
  @AfterAll
  static void closeTheApplication() {
    if (handler != null) {
      context().close();
    }
    PROPERTIES.keySet().forEach(System::clearProperty);
    System.clearProperty("spring.datasource.url");
    handler = null;
  }

  @Test
  @Order(1)
  void startingTheFunctionLoadsNothingAndOpensNoConnection(CapturedOutput output) {
    System.setProperty(
        "spring.datasource.url", environment.getRequiredProperty("spring.datasource.url"));
    PROPERTIES.forEach(System::setProperty);
    handler = new ReadApiHandler();

    assertThat(output.getOut()).doesNotContain("Screener copy loaded");
    assertThat(context().getBean(ScreenerCopyHolder.class).loadAttempts()).isZero();
    assertThat(context().getBean(Clock.class)).isInstanceOf(MovableClock.class);
    assertThat(handlerConnections()).isZero();
  }

  @Test
  @Order(2)
  void refusedRequestsAreForbiddenWithoutAnyStatement(CapturedOutput output) throws IOException {
    List<HttpApiEvent> refused =
        List.of(
            HttpApiEvent.get("/v1/screener/bonds"),
            HttpApiEvent.get("/v1/screener/facets").header(ORIGIN_HEADER, SECRET_A + "x"),
            HttpApiEvent.get("/v1/screener/bonds").query("q=" + "zqxlong".repeat(20)),
            HttpApiEvent.get("/v1/screener/facets").query("issuerSearch=" + "zqxlong".repeat(20)));

    for (HttpApiEvent event : refused) {
      JsonNode response = invoke(event.toStream());
      assertThat(response.get("statusCode").asInt()).isEqualTo(403);
      assertOneCacheControl(response, "no-store");
      JsonNode problem = JSON.readTree(response.get("body").asString());
      assertThat(problem.get("code").asString()).isEqualTo("FORBIDDEN");
    }

    assertThat(handlerConnections()).isZero();
    assertThat(output.getOut()).doesNotContain("Screener copy loaded").doesNotContain("zqxlong");
    List<JsonNode> lines = JsonLines.logs(output, "Screener request served");
    assertThat(lines).hasSize(4);
    for (JsonNode line : lines) {
      assertThat(line.path("outcome").asString()).isEqualTo("FORBIDDEN");
      assertThat(line.path("status").asInt()).isEqualTo(403);
      assertThat(line.path("activeFilterGroups").asInt(-1)).isZero();
      assertThat(line.path("pageSize").asInt(-1)).isZero();
      assertThat(line.path("refreshed").asString()).isEqualTo("false");
      assertThat(UUID.fromString(line.path("correlationId").asString())).isNotNull();
    }
    assertThat(lines)
        .extracting(line -> line.path("correlationId").asString())
        .doesNotHaveDuplicates();
    List<JsonNode> counts = JsonLines.metric(output, "ScreenerRequest");
    assertThat(counts).hasSize(4);
    assertThat(counts)
        .allSatisfy(count -> assertThat(count.path("Outcome").asString()).isEqualTo("FORBIDDEN"));
    assertThat(output.getOut()).doesNotContain(SECRET_A).doesNotContain("203.0.113.1");
  }

  @Test
  @Order(3)
  void eitherSecretIsServedPubliclyForSixtySecondsAndLogged(CapturedOutput output)
      throws IOException {
    LocalDate asOf = LocalDate.ofInstant(clock().instant(), IST);
    seedTradedSecurity(asOf.minusDays(1));

    final JsonNode bonds =
        invoke(
            HttpApiEvent.get("/v1/screener/bonds")
                .query("q=zqxissuer&sort=coupon")
                .header(ORIGIN_HEADER, SECRET_A)
                .toStream());
    final JsonNode facets =
        invoke(HttpApiEvent.get("/v1/screener/facets").header(ORIGIN_HEADER, SECRET_B).toStream());
    // Decision 0025: the position route, whose path holds the ISIN that no line may show
    JsonNode position =
        invoke(
            HttpApiEvent.get("/v1/screener/bonds/" + ISIN + "/position")
                .query("sort=volume&taxTreatment=NOT_KNOWN")
                .header(ORIGIN_HEADER, SECRET_A)
                .toStream());
    assertThat(position.get("statusCode").asInt()).as(position.toString()).isEqualTo(200);
    assertOneCacheControl(position, "public, max-age=60");
    assertThat(JSON.readTree(position.get("body").asString()).get("position").asInt()).isEqualTo(1);

    assertThat(bonds.get("statusCode").asInt()).as(bonds.toString()).isEqualTo(200);
    assertThat(facets.get("statusCode").asInt()).as(facets.toString()).isEqualTo(200);
    assertOneCacheControl(bonds, "public, max-age=60");
    assertOneCacheControl(facets, "public, max-age=60");
    assertThat(JSON.readTree(bonds.get("body").asString()).at("/items/0/isin").asString())
        .isEqualTo(ISIN);

    List<JsonNode> lines = JsonLines.logs(output, "Screener request served");
    assertThat(lines).hasSize(3);
    JsonNode list = lines.get(0);
    assertThat(list.path("level").asString()).isEqualTo("INFO");
    assertThat(list.path("route").asString()).isEqualTo("bonds");
    assertThat(list.path("status").asInt()).isEqualTo(200);
    assertThat(list.path("outcome").asString()).isEqualTo("SUCCESS");
    assertThat(list.path("refreshed").asString()).isEqualTo("true");
    assertThat(list.path("pageSize").asInt()).isEqualTo(1);
    assertThat(list.path("activeFilterGroups").asInt()).isEqualTo(1);
    assertThat(list.path("mode").asString()).isEqualTo("list");
    assertThat(list.path("sort").asString()).isEqualTo("coupon");
    assertThat(list.has("durationMs")).isTrue();
    JsonNode facetsLine = lines.get(1);
    assertThat(facetsLine.path("route").asString()).isEqualTo("facets");
    assertThat(facetsLine.path("refreshed").asString()).isEqualTo("false");
    assertThat(facetsLine.path("mode").asString()).isEqualTo("facets");
    JsonNode positionLine = lines.get(2);
    assertThat(positionLine.path("route").asString()).isEqualTo("position");
    assertThat(positionLine.path("mode").asString()).isEqualTo("position");
    assertThat(positionLine.path("sort").asString()).isEqualTo("volume");
    assertThat(positionLine.path("activeFilterGroups").asInt()).isEqualTo(1);
    assertThat(positionLine.path("pageSize").asInt()).isZero();

    JsonNode loaded = JsonLines.log(output, "Screener copy loaded");
    assertThat(loaded.path("trigger").asString()).isEqualTo("request");
    assertThat(loaded.path("rows").asInt()).isEqualTo(1);
    assertThat(loaded.path("latestTradeDate").asString()).isEqualTo(asOf.minusDays(1).toString());
    assertThat(loaded.path("correlationId").asString())
        .isEqualTo(list.path("correlationId").asString());

    assertMetric(output, "ScreenerRequest", 0, Map.of("Route", "bonds", "Outcome", "SUCCESS"));
    assertMetric(output, "ScreenerRequest", 1, Map.of("Route", "facets", "Outcome", "SUCCESS"));
    assertMetric(output, "ScreenerLatency", 0, Map.of("Route", "bonds", "Refreshed", "true"));
    assertMetric(output, "ScreenerLatency", 1, Map.of("Route", "facets", "Refreshed", "false"));
    assertMetric(output, "ScreenerRequest", 2, Map.of("Route", "position", "Outcome", "SUCCESS"));
    assertMetric(output, "ScreenerLatency", 2, Map.of("Route", "position", "Refreshed", "false"));
    assertMetric(output, "ScreenerCopyLoad", 0, Map.of("Trigger", "request"));
    assertThat(
            JsonLines.metric(output, "ScreenerRequest")
                .get(0)
                .at("/_aws/CloudWatchMetrics/0/Dimensions")
                .toString())
        .isEqualTo("[[\"Route\",\"Outcome\"],[\"Route\"]]");

    assertThat(output.getOut())
        .doesNotContain(ISIN)
        .doesNotContain(ISSUER)
        .doesNotContain("zqxissuer")
        .doesNotContain(SECRET_A)
        .doesNotContain(SECRET_B)
        .doesNotContain("203.0.113.1");
    assertThat(handlerConnections()).isEqualTo(1);
  }

  @Test
  @Order(4)
  void warmUpReloadsAStaleCopyThenReportsItFreshBeforeFiftyFiveMinutes(CapturedOutput output)
      throws IOException {
    clock().advance(Duration.ofMinutes(61));
    assertThat(invokeText(WARM_UP)).isEqualTo("{\"refreshed\":true}");
    clock().advance(Duration.ofMinutes(54));
    assertThat(invokeText(WARM_UP)).isEqualTo("{\"refreshed\":false}");

    JsonNode loaded = JsonLines.log(output, "Screener copy loaded");
    assertThat(loaded.path("trigger").asString()).isEqualTo("warmUp");
    assertThat(loaded.path("replacedAgeSeconds").asLong()).isEqualTo(61 * 60);
    assertThat(JsonLines.logs(output, "Screener warm-up"))
        .extracting(line -> line.path("refreshed").asString())
        .containsExactly("true", "false");
    assertMetric(output, "ScreenerCopyLoad", 0, Map.of("Trigger", "warmUp"));
    assertThat(JsonLines.metric(output, "ScreenerCopyLoad")).hasSize(1);
    assertThat(JsonLines.metric(output, "ScreenerRequest")).isEmpty();
  }

  @Test
  @Order(5)
  void staleCopyWithTheDatabaseDownIsUnavailableWithRetryAfter(CapturedOutput output)
      throws IOException {
    clock().advance(Duration.ofMinutes(7));
    JsonNode response;
    try {
      jdbc.sql("ALTER ROLE processing_reader NOLOGIN").update();
      jdbc.sql(
              """
              SELECT pg_terminate_backend(pid) FROM pg_stat_activity
              WHERE application_name = :name
              """)
          .param("name", APPLICATION_NAME)
          .query()
          .listOfRows();
      response =
          invoke(
              HttpApiEvent.get("/v1/screener/facets").header(ORIGIN_HEADER, SECRET_A).toStream());
    } finally {
      jdbc.sql("ALTER ROLE processing_reader LOGIN").update();
    }

    assertThat(response.get("statusCode").asInt()).as(response.toString()).isEqualTo(503);
    assertThat(response.at("/headers/Retry-After").asString()).isEqualTo("5");
    assertOneCacheControl(response, "no-store");
    JsonNode problem = JSON.readTree(response.get("body").asString());
    assertThat(problem.get("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");

    JsonNode failed = JsonLines.log(output, "Screener copy load failed");
    assertThat(failed.path("level").asString()).isEqualTo("WARN");
    assertThat(failed.path("trigger").asString()).isEqualTo("request");
    assertThat(failed.has("exceptionClass")).isTrue();
    JsonNode line = JsonLines.log(output, "Screener request served");
    assertThat(line.path("status").asInt()).isEqualTo(503);
    assertThat(line.path("outcome").asString()).isEqualTo("SERVER_ERROR");
    assertThat(line.path("refreshed").asString()).isEqualTo("true");
    assertThat(line.path("exceptionClass").asString())
        .isEqualTo(ScreenerCopyUnavailableException.class.getName());
    assertThat(line.path("correlationId").asString())
        .isEqualTo(problem.get("correlationId").asString())
        .isEqualTo(failed.path("correlationId").asString());
    assertMetric(
        output, "ScreenerRequest", 0, Map.of("Route", "facets", "Outcome", "SERVER_ERROR"));
    assertMetric(output, "ScreenerLatency", 0, Map.of("Route", "facets", "Refreshed", "true"));
    assertThat(JsonLines.metric(output, "ScreenerCopyLoad")).isEmpty();
  }

  /** Checks that the API Gateway response holds exactly one {@code Cache-Control} and no CORS. */
  private static void assertOneCacheControl(JsonNode response, String value) {
    List<String> single = new ArrayList<>();
    List<String> names = new ArrayList<>();
    response.get("headers").propertyNames().forEach(names::add);
    for (String name : names) {
      if (name.equalsIgnoreCase("Cache-Control")) {
        single.add(response.get("headers").get(name).asString());
      }
    }
    assertThat(single).containsExactly(value);
    List<String> multi = new ArrayList<>();
    JsonNode multiValue = response.path("multiValueHeaders");
    if (multiValue.isObject()) {
      List<String> multiNames = new ArrayList<>();
      multiValue.propertyNames().forEach(multiNames::add);
      for (String name : multiNames) {
        if (name.equalsIgnoreCase("Cache-Control")) {
          multiValue.get(name).forEach(entry -> multi.add(entry.asString()));
        }
      }
      names.addAll(multiNames);
    }
    assertThat(multi).as("multiValueHeaders").containsExactly(value);
    assertThat(names).noneMatch(name -> name.toLowerCase(Locale.ROOT).startsWith("access-control"));
  }

  private static void assertMetric(
      CapturedOutput output, String name, int index, Map<String, String> dimensions) {
    JsonNode line = JsonLines.metric(output, name).get(index);
    assertThat(line.at("/_aws/CloudWatchMetrics/0/Namespace").asString())
        .isEqualTo("BondPlatform/DataProcessing");
    dimensions.forEach(
        (dimension, value) -> assertThat(line.path(dimension).asString()).isEqualTo(value));
    assertThat(line.get(name).isIntegralNumber()).isTrue();
  }

  private void seedTradedSecurity(LocalDate tradeDate) {
    jdbc.sql(
            """
            INSERT INTO securities_data.securities
              (isin, issuer_name, coupon_rate_value, coupon_rate_unit, field_sources, created_at,
               updated_at)
            VALUES (:isin, :issuer, 8.94, 'PERCENT', '{}', now(), now())
            """)
        .param("isin", ISIN)
        .param("issuer", ISSUER)
        .update();
    jdbc.sql(
            """
            INSERT INTO securities_data.security_daily_market_summaries
              (isin, trade_date, exchange_name, security_code, close_price, traded_volume,
               face_value, source_request_id, source_file, source_location, created_at,
               updated_at)
            VALUES (:isin, :tradeDate, 'BSE', '974000', 101.2500, 5, 1000, :request,
                    's3://data-fetch-service-artifacts/runs/BSE_fgroup.csv', '1', now(), now())
            """)
        .param("isin", ISIN)
        .param("tradeDate", tradeDate)
        .param("request", UUID.randomUUID())
        .update();
  }

  private int handlerConnections() {
    return jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE application_name = :name")
        .param("name", APPLICATION_NAME)
        .query(Integer.class)
        .single();
  }

  private static JsonNode invoke(InputStream event) throws IOException {
    ByteArrayOutputStream response = new ByteArrayOutputStream();
    handler().handleRequest(event, response, new FixedLambdaContext());
    return JSON.readTree(response.toString(StandardCharsets.UTF_8));
  }

  private static String invokeText(String event) throws IOException {
    ByteArrayOutputStream response = new ByteArrayOutputStream();
    handler()
        .handleRequest(
            new ByteArrayInputStream(event.getBytes(StandardCharsets.UTF_8)),
            response,
            new FixedLambdaContext());
    return response.toString(StandardCharsets.UTF_8);
  }

  private static ReadApiHandler handler() {
    if (handler == null) {
      throw new IllegalStateException("The handler is not started");
    }
    return handler;
  }

  private static ConfigurableApplicationContext context() {
    return (ConfigurableApplicationContext)
        WebApplicationContextUtils.getRequiredWebApplicationContext(
            SpringBootLambdaContainerHandler.getInstance().getServletContext());
  }

  private static MovableClock clock() {
    return context().getBean(MovableClock.class);
  }

  /** A clock the test moves forward from the second it is created. */
  static final class MovableClock extends Clock {

    private Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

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

  /**
   * Puts the movable clock in front of the system clock in the context the handler starts; named
   * there by {@code spring.main.sources}, and never found by component scanning.
   */
  @TestConfiguration(proxyBeanMethods = false)
  static class MovableClockConfiguration {

    @Bean
    @Primary
    MovableClock movableClock() {
      return new MovableClock();
    }
  }
}
