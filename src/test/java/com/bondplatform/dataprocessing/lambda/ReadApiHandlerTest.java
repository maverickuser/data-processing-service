package com.bondplatform.dataprocessing.lambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.application.ScreenerCopyUnavailableException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.QueryTimeoutException;

/**
 * Test case U-SCR-15, entry-point part: exactly {@code {"screenerWarmUp": true}} goes to the
 * warm-up, and every other event to the API Gateway proxy, unchanged (LLD section 20.10).
 */
class ReadApiHandlerTest {

  private final AtomicInteger warmUps = new AtomicInteger();
  private final ByteArrayOutputStream proxied = new ByteArrayOutputStream();
  private boolean refreshed = true;

  private final ReadApiHandler handler =
      new ReadApiHandler(
          (event, response, context) -> {
            event.transferTo(proxied);
            response.write("proxied".getBytes(StandardCharsets.UTF_8));
          },
          () -> {
            warmUps.incrementAndGet();
            return refreshed;
          });

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"screenerWarmUp\":true}",
        "{\"screenerWarmUp\": true}",
        " \n{ \"screenerWarmUp\" : true }\n"
      })
  void warmUpEventRunsTheWarmUpAndReportsLoad(String event) throws IOException {
    assertThat(handle(event)).isEqualTo("{\"refreshed\":true}");
    assertThat(warmUps).hasValue(1);
    assertThat(proxied.size()).isZero();
  }

  @Test
  void warmUpThatLoadedNothingReportsFalse() throws IOException {
    refreshed = false;

    assertThat(handle("{\"screenerWarmUp\": true}")).isEqualTo("{\"refreshed\":false}");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"screenerWarmUp\": true, \"extra\": 1}",
        "{\"extra\": null, \"screenerWarmUp\": true}",
        "{\"screenerWarmUp\": true, \"screenerWarmUp\": true}",
        "{\"screenerWarmUp\": true} {}",
        "{\"screenerWarmUp\": false}",
        "{\"screenerWarmUp\": \"true\"}",
        "{\"screenerWarmUp\": 1}",
        "{\"screenerwarmup\": true}",
        "{\"screenerWarmUp\": {\"screenerWarmUp\": true}}",
        "[{\"screenerWarmUp\": true}]",
        "{}",
        "null",
        "true",
        "",
        "{not json",
        "{\"version\":\"2.0\",\"routeKey\":\"$default\",\"rawPath\":\"/v1/securities\"}"
      })
  void everyOtherEventGoesToTheProxyUnchanged(String event) throws IOException {
    assertThat(handle(event)).isEqualTo("proxied");
    assertThat(proxied.toString(StandardCharsets.UTF_8)).isEqualTo(event);
    assertThat(warmUps).hasValue(0);
  }

  @Test
  void anEventBeyondTheBoundReachesTheProxyWhole() throws IOException {
    byte[] event = new byte[ReadApiHandler.MAX_EVENT_BYTES + 10];
    Arrays.fill(event, (byte) ' ');
    event[event.length - 1] = '}';

    handler.handleRequest(
        new ByteArrayInputStream(event), new ByteArrayOutputStream(), new FixedLambdaContext());

    assertThat(proxied.toByteArray()).isEqualTo(event);
    assertThat(warmUps).hasValue(0);
  }

  @Test
  void failedWarmUpFailsTheInvocationAndWritesNothing() {
    ReadApiHandler failing =
        new ReadApiHandler(
            (event, response, context) -> {
              throw new AssertionError("not proxied");
            },
            () -> {
              throw new ScreenerCopyUnavailableException(new QueryTimeoutException("timeout"));
            });
    ByteArrayOutputStream response = new ByteArrayOutputStream();

    assertThatThrownBy(
            () ->
                failing.handleRequest(
                    new ByteArrayInputStream(
                        "{\"screenerWarmUp\": true}".getBytes(StandardCharsets.UTF_8)),
                    response,
                    new FixedLambdaContext()))
        .isInstanceOf(ScreenerCopyUnavailableException.class);
    assertThat(response.size()).isZero();
  }

  private String handle(String event) throws IOException {
    ByteArrayOutputStream response = new ByteArrayOutputStream();
    handler.handleRequest(
        new ByteArrayInputStream(event.getBytes(StandardCharsets.UTF_8)),
        response,
        new FixedLambdaContext());
    return response.toString(StandardCharsets.UTF_8);
  }
}
