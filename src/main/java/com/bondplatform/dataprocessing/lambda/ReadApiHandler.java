package com.bondplatform.dataprocessing.lambda;

import com.amazonaws.serverless.exceptions.ContainerInitializationException;
import com.amazonaws.serverless.proxy.model.AwsProxyResponse;
import com.amazonaws.serverless.proxy.model.HttpApiV2ProxyRequest;
import com.amazonaws.serverless.proxy.spring.SpringBootLambdaContainerHandler;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestStreamHandler;
import com.bondplatform.dataprocessing.DataProcessingApplication;
import com.bondplatform.dataprocessing.lambda.ApiGatewayHandler.HttpEventServer;
import com.bondplatform.dataprocessing.screener.application.ScreenerWarmUp;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import org.springframework.web.context.support.WebApplicationContextUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.BooleanNode;

/**
 * Lambda entry point of the read function (LLD section 20.10). An event that is exactly the JSON
 * object {@code {"screenerWarmUp": true}} runs {@link ScreenerWarmUp} and is answered with {@code
 * {"refreshed": true}} or {@code {"refreshed": false}}. Every other event, including one with any
 * further member, goes to the API Gateway proxy unchanged, as {@link ApiGatewayHandler} would send
 * it. The application context is started once, when Lambda initializes the function.
 */
public class ReadApiHandler implements RequestStreamHandler {

  /** Lambda's limit on a synchronous invocation's payload, which bounds the event read here. */
  static final int MAX_EVENT_BYTES = 6 * 1024 * 1024;

  private static final String WARM_UP_MEMBER = "screenerWarmUp";

  /** Refuses a repeated member and anything after the object, so neither passes as a warm-up. */
  private static final JsonMapper STRICT_JSON =
      JsonMapper.builder()
          .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .build();

  private final HttpEventServer proxy;
  private final BooleanSupplier warmUp;

  /** Used by Lambda: starts the application context. */
  public ReadApiHandler() {
    this(startApplication());
  }

  private ReadApiHandler(
      SpringBootLambdaContainerHandler<HttpApiV2ProxyRequest, AwsProxyResponse> container) {
    this(
        container::proxyStream,
        WebApplicationContextUtils.getRequiredWebApplicationContext(container.getServletContext())
                .getBean(ScreenerWarmUp.class)
            ::warmUp);
  }

  /**
   * Creates a handler that sends warm-up events to {@code warmUp}, which reports whether it loaded
   * the copy, and every other event to {@code proxy}.
   */
  ReadApiHandler(HttpEventServer proxy, BooleanSupplier warmUp) {
    this.proxy = proxy;
    this.warmUp = warmUp;
  }

  /**
   * Runs the warm-up for a warm-up event, or passes the event to the API Gateway proxy.
   *
   * @throws com.bondplatform.dataprocessing.screener.application.ScreenerCopyUnavailableException
   *     when the warm-up's load fails, so Lambda records the invocation as failed
   */
  @Override
  public void handleRequest(InputStream event, OutputStream response, Context context)
      throws IOException {
    byte[] head = event.readNBytes(MAX_EVENT_BYTES);
    if (isWarmUp(head)) {
      boolean refreshed = warmUp.getAsBoolean();
      response.write(("{\"refreshed\":" + refreshed + "}").getBytes(StandardCharsets.UTF_8));
      return;
    }
    // Lambda never sends more than the limit; anything beyond it still reaches the proxy as sent.
    proxy.serve(new SequenceInputStream(new ByteArrayInputStream(head), event), response, context);
  }

  /**
   * Returns whether the event is a JSON object whose only member is {@code screenerWarmUp: true}.
   */
  static boolean isWarmUp(byte[] event) {
    try {
      JsonNode node = STRICT_JSON.readTree(event);
      return node.isObject()
          && node.size() == 1
          && BooleanNode.TRUE.equals(node.get(WARM_UP_MEMBER));
    } catch (JacksonException e) {
      // Not JSON: an event for the proxy, which answers it as it always has.
      return false;
    }
  }

  private static SpringBootLambdaContainerHandler<HttpApiV2ProxyRequest, AwsProxyResponse>
      startApplication() {
    try {
      return SpringBootLambdaContainerHandler.getHttpApiV2ProxyHandler(
          DataProcessingApplication.class);
    } catch (ContainerInitializationException e) {
      throw new IllegalStateException("The application context failed to start", e);
    }
  }
}
