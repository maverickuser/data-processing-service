package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import com.bondplatform.dataprocessing.bondyield.application.DataGenerationMarker;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;

/**
 * Advances the one row of {@code securities_data.screener_data_generation} with a single
 * autocommitted statement. A missing row is an {@code EmptyResultDataAccessException}.
 */
@Repository
public class JdbcDataGenerationMarker implements DataGenerationMarker {

  private static final String ADVANCE =
      "UPDATE securities_data.screener_data_generation SET generation = generation + 1"
          + " RETURNING generation";

  private final NamedParameterJdbcOperations jdbc;

  /** Creates the marker; nothing is written until {@link #advance} is called. */
  public JdbcDataGenerationMarker(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public long advance() {
    return Objects.requireNonNull(jdbc.queryForObject(ADVANCE, Map.of(), Long.class));
  }
}
