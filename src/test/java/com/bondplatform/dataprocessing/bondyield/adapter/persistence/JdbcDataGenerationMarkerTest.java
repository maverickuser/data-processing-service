package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;

/** U-YLD-40, adapter part: the advance returns the new value and fails when no row was updated. */
class JdbcDataGenerationMarkerTest {

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);

  @Test
  void returnsTheNewGeneration() {
    when(jdbc.queryForObject(contains("generation + 1"), anyMap(), eq(Long.class))).thenReturn(5L);

    assertThat(new JdbcDataGenerationMarker(jdbc).advance()).isEqualTo(5);
  }

  @Test
  void updateOfNoRowFails() {
    when(jdbc.queryForObject(contains("generation + 1"), anyMap(), eq(Long.class)))
        .thenThrow(new EmptyResultDataAccessException(1));

    assertThatThrownBy(() -> new JdbcDataGenerationMarker(jdbc).advance())
        .isInstanceOf(EmptyResultDataAccessException.class);
  }
}
