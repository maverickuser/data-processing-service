package com.bondplatform.dataprocessing.shared.adapter.database;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The SQL itself is checked against PostgreSQL by {@code ScreenerIndexMigrationsIT}. */
class JdbcIndexCatalogTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "security_cash_flows_partial_redemptions",
        "securities_data.x; DROP TABLE securities_data.securities",
        "securities_data.\"Quoted\"",
        "a.b.c"
      })
  void refusesToDropAnythingButPlainSchemaQualifiedNames(String name) {
    DataSource dataSource = mock(DataSource.class);

    assertThatThrownBy(() -> new JdbcIndexCatalog(dataSource).dropConcurrently(name))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(dataSource);
  }
}
