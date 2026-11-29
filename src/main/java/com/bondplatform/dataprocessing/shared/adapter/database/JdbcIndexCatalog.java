package com.bondplatform.dataprocessing.shared.adapter.database;

import java.util.List;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reads and drops indexes through PostgreSQL's catalog. Every statement runs in its own autocommit
 * session, outside any transaction, as {@code DROP INDEX CONCURRENTLY} requires.
 */
public final class JdbcIndexCatalog implements IndexCatalog {

  /** A schema-qualified name of plain lower-case identifiers, which needs no quoting. */
  private static final Pattern QUALIFIED_NAME =
      Pattern.compile("[a-z_][a-z0-9_]*\\.[a-z_][a-z0-9_]*");

  private final JdbcClient jdbc;

  /** Creates a catalog reading the database the data source logs in to. */
  public JdbcIndexCatalog(DataSource dataSource) {
    this.jdbc = JdbcClient.create(dataSource);
  }

  @Override
  public List<String> invalidIndexes() {
    return jdbc.sql(
            """
            SELECT nspname || '.' || relname FROM pg_index
            JOIN pg_class ON pg_class.oid = indexrelid
            JOIN pg_namespace ON pg_namespace.oid = relnamespace
            WHERE NOT indisvalid AND nspname IN ('securities_data', 'data_processing')
            ORDER BY 1
            """)
        .query(String.class)
        .list();
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the name is not a schema-qualified plain identifier
   */
  @Override
  public void dropConcurrently(String qualifiedIndexName) {
    if (!QUALIFIED_NAME.matcher(qualifiedIndexName).matches()) {
      throw new IllegalArgumentException(
          "Not a schema-qualified index name: " + qualifiedIndexName);
    }
    jdbc.sql("DROP INDEX CONCURRENTLY IF EXISTS " + qualifiedIndexName).update();
  }
}
