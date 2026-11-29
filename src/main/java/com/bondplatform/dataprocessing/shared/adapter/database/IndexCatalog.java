package com.bondplatform.dataprocessing.shared.adapter.database;

import java.util.List;

/**
 * The indexes of the {@code securities_data} and {@code data_processing} schemas as the database
 * catalog records them. The migration function reads it before and after {@code migrate} and
 * changes it only in repair mode (LLD section 22.1).
 */
public interface IndexCatalog {

  /**
   * Returns the schema-qualified name of every index of the two schemas that is {@code INVALID},
   * such as one left by a failed concurrent build, in name order.
   */
  List<String> invalidIndexes();

  /**
   * Drops the schema-qualified index with {@code DROP INDEX CONCURRENTLY IF EXISTS}, so writers to
   * its table are not blocked.
   */
  void dropConcurrently(String qualifiedIndexName);
}
