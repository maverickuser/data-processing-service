package com.bondplatform.dataprocessing.admission.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.admission.application.RefetchList;
import com.bondplatform.dataprocessing.contract.adapter.config.ClasspathContractCatalog;
import com.bondplatform.dataprocessing.contract.adapter.config.ContractProperties.ContractPair;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** U-ADM-08: the refetch list's statement, parameters and paging (decision 0026, LLD 25.4). */
class JdbcRefetchListTest {

  private static final ContractRegistry CONTRACTS =
      new ClasspathContractCatalog(
              new YamlContractLoader(), new ContractValidator(RuleRegistry.standard()))
          .load(List.of(new ContractPair("nsdl-security-json-v5", "nsdl-security-mapping-v5")));

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
  private final ArgumentCaptor<TransactionDefinition> definition =
      ArgumentCaptor.forClass(TransactionDefinition.class);
  private final JdbcRefetchList list = new JdbcRefetchList(jdbc, manager, CONTRACTS);

  @SuppressWarnings("unchecked")
  private ArgumentCaptor<SqlParameterSource> answer(List<Isin> rows) {
    when(manager.getTransaction(definition.capture())).thenReturn(new SimpleTransactionStatus());
    ArgumentCaptor<SqlParameterSource> parameters =
        ArgumentCaptor.forClass(SqlParameterSource.class);
    when(jdbc.query(eq(JdbcRefetchList.REFETCH), parameters.capture(), any(RowMapper.class)))
        .thenReturn(rows);
    return parameters;
  }

  private static List<Isin> isins(int count) {
    return IntStream.range(0, count)
        .mapToObj(n -> Isin.of(String.format("INE%06dA01", n)))
        .toList();
  }

  @Test
  @SuppressWarnings("unchecked")
  void bindsTheCurrentNsdlSourceVersionTheCursorAndOneMoreThanOnePage() {
    ArgumentCaptor<SqlParameterSource> parameters = answer(isins(2));

    RefetchList.Page page = list.page(Isin.of("INE000000Z01"));

    assertThat(page).isEqualTo(new RefetchList.Page(true, null, isins(2)));
    MapSqlParameterSource bound = (MapSqlParameterSource) parameters.getValue();
    assertThat(bound.getValues())
        .containsEntry("afterIsin", "INE000000Z01")
        .containsEntry("datasetUrn", "urn:bond-platform:dataset:nsdl-security")
        .containsEntry("sourceId", "nsdl-security-json")
        .containsEntry("sourceVersion", "v5")
        .containsEntry("limit", 1_001);
    assertThat(definition.getValue().isReadOnly()).isTrue();
    InOrder order = inOrder(jdbc);
    order.verify(jdbc).queryForMap(eq(JdbcRefetchList.LOCAL_LIMITS), anyMap());
    order
        .verify(jdbc)
        .query(eq(JdbcRefetchList.REFETCH), any(SqlParameterSource.class), any(RowMapper.class));
  }

  @Test
  void noCursorStartsBeforeEveryIsin() {
    ArgumentCaptor<SqlParameterSource> parameters = answer(List.of());

    assertThat(list.page(null)).isEqualTo(new RefetchList.Page(true, null, List.of()));
    assertThat(((MapSqlParameterSource) parameters.getValue()).getValues())
        .containsEntry("afterIsin", "");
  }

  @Test
  void exactlyOnePageIsDone() {
    answer(isins(1_000));

    assertThat(list.page(null).done()).isTrue();
  }

  @Test
  void moreThanOnePageStopsAtTheThousandthIsin() {
    answer(isins(1_001));

    RefetchList.Page page = list.page(null);

    assertThat(page.done()).isFalse();
    assertThat(page.isins()).hasSize(1_000);
    assertThat(page.nextIsin()).isEqualTo(isins(1_000).get(999));
  }

  @Test
  void statementSelectsTheUniverseWithoutCurrentDetailsUnderTenSecondTimeout() {
    assertThat(JdbcRefetchList.LOCAL_LIMITS).contains("'statement_timeout', '10s', true");
    assertThat(JdbcRefetchList.REFETCH)
        .contains(
            "u.trade_date > a.anchor_date - interval '12 months'",
            "u.trade_date <= a.anchor_date",
            "exchange_name = 'BSE'",
            "r.ordering_group = 'isin:' || s.isin",
            "r.status IN ('COMPLETED', 'COMPLETED_WITH_ERRORS')",
            "r.source_contract_id = :sourceId",
            "r.source_contract_version = :sourceVersion",
            "OR (s.security_name IS NULL AND s.industry_basic IS NULL)",
            "s.isin COLLATE \"C\" > :afterIsin",
            "ORDER BY s.isin COLLATE \"C\"");
  }
}
