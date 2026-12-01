package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amazonaws.serverless.proxy.spring.SpringBootLambdaContainerHandler;
import com.bondplatform.dataprocessing.persistence.PostgresIntegrationTest;
import com.bondplatform.dataprocessing.screener.application.ScreenerCopyUnavailableException;
import jakarta.servlet.ServletContext;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.web.context.support.WebApplicationContextUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test case U-SCR-15 through the real entry point: {@link ReadApiHandler} starts its own
 * application context, as it does in Lambda, finds the warm-up in it, and loads the screener copy
 * from PostgreSQL; other events are served by the API Gateway proxy. A load that times out on a
 * locked table fails the invocation and leaves no copy (LLD sections 20.9 and 20.10).
 */
@ExtendWith(OutputCaptureExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReadApiHandlerIT extends PostgresIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String WARM_UP = "{\"screenerWarmUp\": true}";
  private static final List<String> DATABASE_PROPERTIES =
      List.of("spring.datasource.url", "spring.datasource.username", "spring.datasource.password");

  private static @Nullable ReadApiHandler handler;

  @Autowired private Environment environment;
  @Autowired private DataSource dataSource;

  @BeforeEach
  void startApplicationOnce() {
    if (handler == null) {
      for (String property : DATABASE_PROPERTIES) {
        System.setProperty(property, environment.getRequiredProperty(property));
      }
      handler = new ReadApiHandler();
    }
  }

  /**
   * Closes the context the handler started, so its connection pool does not outlive this class, and
   * forgets the database settings.
   */
  @AfterAll
  static void closeTheApplication() {
    if (handler != null) {
      ServletContext servletContext =
          SpringBootLambdaContainerHandler.getInstance().getServletContext();
      ((ConfigurableApplicationContext)
              WebApplicationContextUtils.getRequiredWebApplicationContext(servletContext))
          .close();
    }
    DATABASE_PROPERTIES.forEach(System::clearProperty);
    handler = null;
  }

  // Runs first, while the environment holds no copy.
  @Test
  @Order(1)
  void warmUpWhoseLoadTimesOutFailsTheInvocation(CapturedOutput output) throws Exception {
    try (Connection locker = dataSource.getConnection()) {
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute(
            "LOCK TABLE securities_data.security_daily_market_summaries IN ACCESS EXCLUSIVE MODE");
        assertThatThrownBy(() -> invoke(WARM_UP))
            .isInstanceOf(ScreenerCopyUnavailableException.class)
            .hasCauseInstanceOf(QueryTimeoutException.class);
      } finally {
        locker.rollback();
      }
    }
    JsonNode failed = JsonLines.log(output, "Screener copy load failed");
    assertThat(failed.path("level").asString()).isEqualTo("WARN");
    assertThat(failed.path("trigger").asString()).isEqualTo("warmUp");
    assertThat(failed.path("exceptionClass").asString())
        .isEqualTo(QueryTimeoutException.class.getName());
  }

  @Test
  @Order(2)
  void theWarmUpLoadsTheCopyOnceThenReportsItFresh(CapturedOutput output) throws IOException {
    assertThat(invoke(WARM_UP)).isEqualTo("{\"refreshed\":true}");
    assertThat(invoke(WARM_UP)).isEqualTo("{\"refreshed\":false}");

    JsonNode loaded = JsonLines.log(output, "Screener copy loaded");
    assertThat(loaded.path("trigger").asString()).isEqualTo("warmUp");
    assertThat(loaded.path("rows").asInt(-1)).isZero();
    assertThat(loaded.has("durationMs")).isTrue();
    assertThat(JsonLines.log(output, "Screener warm-up").path("refreshed").asString())
        .isEqualTo("true");
  }

  @Test
  @Order(3)
  void apiGatewayEventIsServedAsBefore() throws IOException {
    HttpApiResponse response =
        HttpApiResponse.of(handler(), HttpApiEvent.get("/v1/securities/INE000000A01"));

    assertThat(response.status()).isEqualTo(404);
    assertThat(response.json().path("code").asString()).isEqualTo("NOT_FOUND");
  }

  @Test
  @Order(4)
  void warmUpEventWithAnotherMemberIsNotWarmUp() throws IOException {
    String response = invoke("{\"screenerWarmUp\": true, \"rawPath\": \"/v1/securities\"}");

    JsonNode answer = JSON.readTree(response);
    assertThat(answer.has("refreshed")).isFalse();
    assertThat(answer.path("statusCode").isInt()).isTrue();
  }

  private static String invoke(String event) throws IOException {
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
}
