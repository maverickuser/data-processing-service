package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends API Gateway events through the Lambda entry point and checks that every kind of request
 * error keeps its own status and has this service's problem shape.
 */
class HttpErrorResponsesIT {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String ORIGIN_HEADER = "X-Screener-Origin-Secret";

  /** The test-only value in the test application.yaml. */
  private static final String TEST_ORIGIN_SECRET = "test-origin-value-not-used-in-any-deployment";

  private static ApiGatewayHandler handler;

  @BeforeAll
  static void startApplication() {
    handler = new ApiGatewayHandler();
  }

  static Stream<Arguments> requestErrors() {
    return Stream.of(
        error("unknown route", HttpApiEvent.get("/v1/unknown"), 404, "NOT_FOUND"),
        error("wrong method", HttpApiEvent.post("/test-probe/dated"), 405, "METHOD_NOT_ALLOWED"),
        error("missing parameter", HttpApiEvent.get("/test-probe/dated"), 400, "INVALID_REQUEST"),
        error(
            "malformed date",
            HttpApiEvent.get("/test-probe/dated").query("tradeDate=2026-13-45"),
            400,
            "INVALID_REQUEST"),
        error(
            "unacceptable response type",
            HttpApiEvent.get("/test-probe/dated")
                .query("tradeDate=2026-01-01")
                .header("accept", "application/xml"),
            406,
            "NOT_ACCEPTABLE"),
        error(
            "unsupported content type",
            HttpApiEvent.post("/test-probe/echo").body("text/plain", "hello"),
            415,
            "UNSUPPORTED_MEDIA_TYPE"),
        error(
            "refused character set",
            HttpApiEvent.post("/test-probe/echo")
                .body("application/json; charset=iso-8859-1", "{\"value\": 1}"),
            415,
            "UNSUPPORTED_MEDIA_TYPE"),
        error(
            "malformed JSON body",
            HttpApiEvent.post("/test-probe/echo").body("application/json", "{not json"),
            400,
            "INVALID_REQUEST"),
        error("unexpected failure", HttpApiEvent.get("/test-probe/failing"), 500, "INTERNAL_ERROR"),
        error(
            "screener route without origin header",
            HttpApiEvent.get("/v1/screener/bonds"),
            403,
            "FORBIDDEN"),
        error(
            "screener route with a wrong origin header",
            HttpApiEvent.get("/v1/screener/facets").header(ORIGIN_HEADER, "wrong"),
            403,
            "FORBIDDEN"),
        error(
            "screener route with an accepted origin value followed by a comma",
            HttpApiEvent.get("/v1/screener/bonds")
                .header(ORIGIN_HEADER, TEST_ORIGIN_SECRET + ",anything"),
            403,
            "FORBIDDEN"),
        error(
            "screener route with a malformed character set and no origin header",
            HttpApiEvent.post("/v1/screener/bonds")
                .body("application/json; charset=\"x y\"", "{\"value\": 1}"),
            403,
            "FORBIDDEN"));
  }

  // U-SCR-11 through the real filter chain: a refused request never reaches the controller, while
  // an accepted one does and is refused there by the parser, before the copy is touched (this
  // context has no database). U-SCR-07: both problems are no-store.
  @Test
  void screenerRouteWithoutTheOriginSecretIsForbiddenBeforeItsQueryIsRead() throws IOException {
    JsonNode response =
        send(HttpApiEvent.get("/v1/screener/bonds").query("ratingGrade=AAA&pageSize=100000"));

    assertThat(response.get("statusCode").asInt()).isEqualTo(403);
    assertThat(response.get("headers").get("Cache-Control").asString()).isEqualTo("no-store");
    assertThat(JSON.readTree(response.get("body").asString()).get("detail").asString())
        .isEqualTo("The screener routes are served only through the bond screener site.");
  }

  @Test
  void screenerRouteWithAnAcceptedOriginSecretGoesPastTheCheck() throws IOException {
    JsonNode response =
        send(
            HttpApiEvent.get("/v1/screener/bonds")
                .query("pageSize=100000")
                .header(ORIGIN_HEADER, TEST_ORIGIN_SECRET));

    assertThat(response.get("statusCode").asInt()).isEqualTo(400);
    assertThat(response.get("headers").get("Cache-Control").asString()).isEqualTo("no-store");
    assertThat(response.get("body").asString())
        .doesNotContain(TEST_ORIGIN_SECRET)
        .doesNotContain("pageSize")
        .doesNotContain("100000");
    assertThat(response.get("headers").propertyNames())
        .noneMatch(name -> name.toLowerCase(Locale.ROOT).startsWith("access-control"));
  }

  @Test
  void lowerCaseHeaderNameAsApiGatewaySendsItIsAccepted() throws IOException {
    JsonNode response =
        send(
            HttpApiEvent.get("/v1/screener/facets")
                .query("sort=rating")
                .header("x-screener-origin-secret", TEST_ORIGIN_SECRET));

    assertThat(response.get("statusCode").asInt()).isEqualTo(400);
    assertThat(JSON.readTree(response.get("body").asString()).get("code").asString())
        .isEqualTo("INVALID_REQUEST");
  }

  @Test
  void otherRoutesNeedNoOriginSecret() throws IOException {
    JsonNode response = send(HttpApiEvent.get("/test-probe/dated").query("tradeDate=2026-01-01"));

    assertThat(response.get("statusCode").asInt()).isEqualTo(200);
  }

  @ParameterizedTest
  @MethodSource("requestErrors")
  void requestErrorKeepsItsStatusAndProblemShape(HttpApiEvent event, int status, String code)
      throws IOException {
    JsonNode response = send(event);

    assertThat(response.get("statusCode").asInt()).isEqualTo(status);
    assertThat(response.get("headers").get("Content-Type").asString())
        .startsWith("application/problem+json");
    JsonNode problem = JSON.readTree(response.get("body").asString());
    assertThat(problem.get("status").asInt()).isEqualTo(status);
    assertThat(problem.get("code").asString()).isEqualTo(code);
    assertThat(problem.get("type").asString()).startsWith("urn:bond-platform:problem:");
    assertThat(problem.get("title").asString()).isNotBlank();
    assertThat(problem.get("detail").asString()).isNotBlank().doesNotContain("secret");
    assertThat(problem.get("instance").asString()).startsWith("urn:uuid:");
    assertThat(problem.get("correlationId").asString()).isNotBlank();
    assertThat(response.get("headers").get("X-Content-Type-Options").asString())
        .isEqualTo("nosniff");
    assertThat(response.get("headers").get("Content-Security-Policy").asString())
        .isEqualTo("default-src 'none'; frame-ancestors 'none'");
  }

  @Test
  void wrongMethodResponseNamesTheAllowedMethod() throws IOException {
    JsonNode response = send(HttpApiEvent.post("/test-probe/dated"));

    assertThat(response.get("headers").get("Allow").asString()).isEqualTo("GET");
  }

  @Test
  void unknownRouteDetailDoesNotEchoFrameworkInternals() throws IOException {
    JsonNode response = send(HttpApiEvent.get("/v1/unknown"));

    assertThat(JSON.readTree(response.get("body").asString()).get("detail").asString())
        .isEqualTo("No resource exists at this path.");
  }

  @Test
  void validRequestSucceeds() throws IOException {
    JsonNode response = send(HttpApiEvent.get("/test-probe/dated").query("tradeDate=2026-01-01"));

    assertThat(response.get("statusCode").asInt()).isEqualTo(200);
    assertThat(JSON.readTree(response.get("body").asString()).get("tradeDate").asString())
        .isEqualTo("2026-01-01");
    assertThat(response.get("headers").get("X-Content-Type-Options").asString())
        .isEqualTo("nosniff");
  }

  @Test
  void malformedParameterIsNamedWithoutEchoingItsValue() throws IOException {
    JsonNode response = send(HttpApiEvent.get("/test-probe/dated").query("tradeDate=%3Cscript%3E"));

    assertThat(response.get("statusCode").asInt()).isEqualTo(400);
    assertThat(response.get("headers").get("X-Content-Type-Options").asString())
        .isEqualTo("nosniff");
    assertThat(JSON.readTree(response.get("body").asString()).get("detail").asString())
        .isEqualTo("The tradeDate parameter is not valid.");
  }

  @Test
  void fractionalNumbersRoundTripExactly() throws IOException {
    JsonNode response =
        send(
            HttpApiEvent.post("/test-probe/echo")
                .body("application/json", "{\"amount\": 89400.10, \"large\": 1E+3}"));

    assertThat(response.get("statusCode").asInt()).isEqualTo(200);
    assertThat(response.get("body").asString()).contains("89400.10").contains("1000");
  }

  private static JsonNode send(HttpApiEvent event) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    handler.handleRequest(event.toStream(), output, new FixedLambdaContext());
    return JSON.readTree(output.toString(StandardCharsets.UTF_8));
  }

  private static Arguments error(String name, HttpApiEvent event, int status, String code) {
    return Arguments.of(Named.of(name, event), status, code);
  }
}
