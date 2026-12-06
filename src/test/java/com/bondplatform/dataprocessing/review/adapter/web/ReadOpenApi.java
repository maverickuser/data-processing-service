package com.bondplatform.dataprocessing.review.adapter.web;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads the read OpenAPI document so tests can hold every read response against it. Public for the
 * screener's contract test (I-READ-06), which lives in the screener package.
 */
public final class ReadOpenApi {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final JsonNode DOCUMENT =
      JSON.readTree(Path.of("docs/specs/data-processing-service-read-openapi.json").toFile());
  private static final SchemaRegistry SCHEMAS =
      SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

  private ReadOpenApi() {}

  /**
   * Returns how a response breaks the read OpenAPI document; empty when the operation documents its
   * status and content type and the body satisfies the documented schema. OpenAPI 3.1 schemas are
   * JSON Schema 2020-12, so they are checked as written, {@code format} keywords included.
   *
   * @param path the operation's path template, such as {@code /v1/securities/{isin}}
   */
  public static List<String> violations(String path, int status, String contentType, String body) {
    JsonNode operation = DOCUMENT.path("paths").path(path).path("get");
    if (operation.isMissingNode()) {
      return List.of("GET " + path + " is not documented");
    }
    JsonNode response = resolved(operation.path("responses").path(String.valueOf(status)));
    if (response.isMissingNode()) {
      return List.of("Status " + status + " is not documented for GET " + path);
    }
    int parameters = contentType.indexOf(';');
    String mediaType =
        (parameters < 0 ? contentType : contentType.substring(0, parameters)).strip();
    JsonNode schema = response.path("content").path(mediaType).path("schema");
    if (schema.isMissingNode()) {
      return List.of(mediaType + " is not documented for " + status + " of GET " + path);
    }
    ObjectNode root = (ObjectNode) schema.deepCopy();
    root.set("components", DOCUMENT.get("components"));
    Schema validator = SCHEMAS.getSchema(root);
    List<String> violations = new ArrayList<>();
    validator
        .validate(
            body,
            InputFormat.JSON,
            context -> context.executionConfig(config -> config.formatAssertionsEnabled(true)))
        .forEach(error -> violations.add(error.toString()));
    return violations;
  }

  /** Returns the paths and statuses the document lists for GET, as {@code "path status"}. */
  public static List<String> documentedResponses() {
    List<String> documented = new ArrayList<>();
    DOCUMENT
        .get("paths")
        .properties()
        .forEach(
            path ->
                path.getValue()
                    .path("get")
                    .path("responses")
                    .propertyNames()
                    .forEach(status -> documented.add(path.getKey() + " " + status)));
    return documented;
  }

  /**
   * Returns how a response's headers break the headers its operation documents for the status: each
   * documented header must be present once and satisfy its schema, such as a {@code const}. Empty
   * when the status documents no header.
   *
   * @param headers each documented header's values in the response, by name
   */
  public static List<String> headerViolations(
      String path, int status, Map<String, List<String>> headers) {
    JsonNode documented =
        resolved(
                DOCUMENT
                    .path("paths")
                    .path(path)
                    .path("get")
                    .path("responses")
                    .path(String.valueOf(status)))
            .path("headers");
    List<String> violations = new ArrayList<>();
    documented
        .properties()
        .forEach(
            header -> {
              String name = header.getKey();
              List<String> values = headers.getOrDefault(name, List.of());
              if (values.size() != 1) {
                violations.add(name + " appears " + values.size() + " times, not once");
                return;
              }
              JsonNode schema = resolvedHeader(header.getValue()).path("schema");
              String value = values.get(0);
              // A header is text: a decimal integer is checked as a number, anything else as a
              // string
              String json = value.matches("-?[0-9]{1,18}") ? value : JSON.writeValueAsString(value);
              ObjectNode root = (ObjectNode) schema.deepCopy();
              SCHEMAS
                  .getSchema(root)
                  .validate(json, InputFormat.JSON)
                  .forEach(error -> violations.add(name + ": " + error));
            });
    return violations;
  }

  /** Returns the header names the operation documents for a status. */
  public static List<String> documentedHeaders(String path, int status) {
    return List.copyOf(
        resolved(
                DOCUMENT
                    .path("paths")
                    .path(path)
                    .path("get")
                    .path("responses")
                    .path(String.valueOf(status)))
            .path("headers")
            .propertyNames());
  }

  // A header may be a reference into components.headers
  private static JsonNode resolvedHeader(JsonNode header) {
    JsonNode reference = header.path("$ref");
    if (reference.isMissingNode()) {
      return header;
    }
    String name = reference.asString().substring("#/components/headers/".length());
    return DOCUMENT.path("components").path("headers").path(name);
  }

  // A response may be a reference into components.responses
  private static JsonNode resolved(JsonNode response) {
    JsonNode reference = response.path("$ref");
    if (reference.isMissingNode()) {
      return response;
    }
    String name = reference.asString().substring("#/components/responses/".length());
    return DOCUMENT.path("components").path("responses").path(name);
  }
}
