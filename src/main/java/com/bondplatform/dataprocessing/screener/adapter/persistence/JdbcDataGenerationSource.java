package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.DataGenerationSource;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads the one row of {@code securities_data.screener_data_generation} in its own autocommit
 * statement, with a query timeout of {@value #QUERY_TIMEOUT_SECONDS} seconds. A missing row is an
 * {@code EmptyResultDataAccessException}. Creating it opens no connection.
 */
@Repository
public class JdbcDataGenerationSource implements DataGenerationSource {

  static final int QUERY_TIMEOUT_SECONDS = 2;

  private static final String CURRENT =
      "SELECT generation FROM securities_data.screener_data_generation";

  private final JdbcTemplate jdbc;

  /** Creates the source with its own template, so the timeout applies to this read alone. */
  public JdbcDataGenerationSource(DataSource dataSource) {
    this.jdbc = new JdbcTemplate(dataSource);
    this.jdbc.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
  }

  @Override
  public long current() {
    return Objects.requireNonNull(jdbc.queryForObject(CURRENT, Long.class));
  }
}
