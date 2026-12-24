package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;

/** U-SCR-44, adapter part: the counter read's query timeout and a missing row (LLD 20.11). */
class JdbcDataGenerationSourceTest {

  private final DataSource dataSource = mock(DataSource.class);
  private final Statement statement = mock(Statement.class);
  private final ResultSet rows = mock(ResultSet.class);

  @Test
  void creatingItOpensNoConnection() {
    new JdbcDataGenerationSource(dataSource);

    verifyNoInteractions(dataSource);
  }

  @Test
  void readsTheCounterWithTwoSecondQueryTimeout() throws SQLException {
    connect();
    ResultSetMetaData columns = mock(ResultSetMetaData.class);
    when(columns.getColumnCount()).thenReturn(1);
    when(rows.getMetaData()).thenReturn(columns);
    when(rows.next()).thenReturn(true, false);
    when(rows.getLong(1)).thenReturn(7L);

    assertThat(new JdbcDataGenerationSource(dataSource).current()).isEqualTo(7);

    verify(statement).setQueryTimeout(2);
  }

  @Test
  void missingRowIsAnEmptyResultFailure() throws SQLException {
    connect();

    assertThatThrownBy(() -> new JdbcDataGenerationSource(dataSource).current())
        .isInstanceOf(EmptyResultDataAccessException.class);
  }

  private void connect() throws SQLException {
    Connection connection = mock(Connection.class);
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.createStatement()).thenReturn(statement);
    when(statement.executeQuery(anyString())).thenReturn(rows);
  }
}
