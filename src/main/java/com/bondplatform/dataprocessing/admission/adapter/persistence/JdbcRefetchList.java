package com.bondplatform.dataprocessing.admission.adapter.persistence;

import com.bondplatform.dataprocessing.admission.application.RefetchList;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.domain.ContractId;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads the refetch list (LLD section 25.4) with one statement in a read-only transaction under a
 * 10-second statement timeout. The window is the screener's, {@code (anchor − 12 months, anchor]},
 * with the anchor the latest BSE trade date; with no BSE summary the list is empty.
 */
@Repository
public class JdbcRefetchList implements RefetchList {

  static final String LOCAL_LIMITS =
      "SELECT set_config('statement_timeout', '10s', true) AS statement_timeout";

  static final String REFETCH =
      """
      WITH anchor AS (
        SELECT max(trade_date) AS anchor_date
        FROM securities_data.security_daily_market_summaries
        WHERE exchange_name = 'BSE'
      )
      SELECT s.isin
      FROM securities_data.securities s CROSS JOIN anchor a
      WHERE s.isin COLLATE "C" > :afterIsin
        AND EXISTS (SELECT 1 FROM securities_data.security_daily_market_summaries u
                    WHERE u.isin = s.isin AND u.exchange_name = 'BSE'
                      AND u.trade_date > a.anchor_date - interval '12 months'
                      AND u.trade_date <= a.anchor_date)
        AND (NOT EXISTS (SELECT 1 FROM data_processing.ingestion_requests r
                         WHERE r.ordering_group = 'isin:' || s.isin
                           AND r.dataset_urn = :datasetUrn
                           AND r.status IN ('COMPLETED', 'COMPLETED_WITH_ERRORS')
                           AND r.source_contract_id = :sourceId
                           AND r.source_contract_version = :sourceVersion)
             OR (s.security_name IS NULL AND s.industry_basic IS NULL))
      ORDER BY s.isin COLLATE "C"
      LIMIT :limit
      """;

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnly;
  private final ContractRegistry contracts;

  /** Creates the list; nothing is read until {@link #page} is called. */
  public JdbcRefetchList(
      NamedParameterJdbcOperations jdbc,
      PlatformTransactionManager transactionManager,
      ContractRegistry contracts) {
    this.jdbc = jdbc;
    this.readOnly = new TransactionTemplate(transactionManager);
    readOnly.setReadOnly(true);
    this.contracts = contracts;
  }

  @Override
  public Page page(@Nullable Isin afterIsin) {
    ContractId source = contracts.contractsFor(ReprocessDataset.NSDL.urn()).source().id();
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("afterIsin", afterIsin == null ? "" : afterIsin.value())
            .addValue("datasetUrn", ReprocessDataset.NSDL.urn().value())
            .addValue("sourceId", source.id())
            .addValue("sourceVersion", source.version())
            .addValue("limit", PAGE_SIZE + 1);
    List<Isin> found =
        Objects.requireNonNull(
            readOnly.execute(
                status -> {
                  jdbc.queryForMap(LOCAL_LIMITS, Map.of());
                  return jdbc.query(
                      REFETCH, parameters, (row, n) -> Isin.of(row.getString("isin")));
                }));
    if (found.size() <= PAGE_SIZE) {
      return new Page(true, null, found);
    }
    List<Isin> page = found.subList(0, PAGE_SIZE);
    return new Page(false, page.get(PAGE_SIZE - 1), page);
  }
}
