package com.bondplatform.dataprocessing.screener.adapter.web;

import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Writes a response record as the application does and reads it back, decimals kept exact. */
final class ResponseJson {

  private static final JsonMapper WRITER =
      JsonMapper.builder().enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN).build();
  private static final JsonMapper READER =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private ResponseJson() {}

  /** The body's JSON text. */
  static String text(Object body) {
    return WRITER.writeValueAsString(body);
  }

  /** The body as a tree. */
  static JsonNode tree(Object body) {
    return READER.readTree(text(body));
  }
}
