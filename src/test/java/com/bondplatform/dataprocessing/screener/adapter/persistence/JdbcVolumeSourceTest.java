package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;

/** Review R7 of decision 0015: a transaction that cannot begin fails as a resource failure. */
class JdbcVolumeSourceTest {

  @Test
  void transactionThatCannotBeginFailsAsResourceFailure() {
    NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    CannotCreateTransactionException unreachable =
        new CannotCreateTransactionException("Could not open JDBC Connection");
    when(transactions.getTransaction(any())).thenThrow(unreachable);
    JdbcVolumeSource source = new JdbcVolumeSource(jdbc, transactions);

    assertThatThrownBy(
            () ->
                source.read(
                    Set.of(Isin.of("INE831R08076")),
                    LocalDate.parse("2026-06-01"),
                    LocalDate.parse("2026-06-30")))
        .isInstanceOf(DataAccessResourceFailureException.class)
        .hasMessage("The volume series transaction failed")
        .hasCause(unreachable);
    verifyNoInteractions(jdbc);
  }
}
