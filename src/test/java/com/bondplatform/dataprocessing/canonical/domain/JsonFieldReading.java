package com.bondplatform.dataprocessing.canonical.domain;

import com.bondplatform.dataprocessing.contract.domain.FieldType;
import com.bondplatform.dataprocessing.contract.domain.SourceContract.JsonField;
import com.bondplatform.dataprocessing.contract.domain.SourceValue;

/** Reads a value as a contract field that keeps its raw value in errors, for test fixtures. */
public final class JsonFieldReading {

  private JsonFieldReading() {}

  /** Reads {@code value} as the field {@code name} of the given type, found at {@code path}. */
  public static JsonCanonicalField read(
      JsonFieldReader reader, String name, String path, FieldType type, SourceValue value) {
    return reader.read(new JsonField(name, path, type, false), path, value);
  }
}
