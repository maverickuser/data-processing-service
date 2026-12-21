package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.BondDetailSource;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldCompounding;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads one security's bond details (LLD section 20.12, decision 0014) with four statements on its
 * primary key and {@code isin} columns, in one read-only {@code REPEATABLE READ} transaction with a
 * 5-second statement timeout. {@code NUMERIC} values keep their stored scale.
 */
@Repository
public class JdbcBondDetailSource implements BondDetailSource {

  private static final String LOCAL_LIMITS =
      "SELECT set_config('statement_timeout', '5s', true) AS statement_timeout";

  private static final String SECURITY =
      """
      SELECT allotment_date, original_face_value, asset_coverage_basis, asset_coverage_value
      FROM securities_data.securities
      WHERE isin = :isin
      """;

  private static final String COLLATERAL_ASSETS =
      """
      SELECT asset_type, collateral_description, remarks
      FROM securities_data.security_collateral_assets
      WHERE isin = :isin
      ORDER BY first_recorded_at, id
      """;

  private static final String SCHEDULED_CASH_FLOWS =
      """
      SELECT event_type, due_date, record_date, amount_payable, new_face_value, first_recorded_at
      FROM securities_data.security_cash_flows
      WHERE isin = :isin AND source_category = 'SCHEDULE'
      ORDER BY due_date, first_recorded_at, id
      """;

  private static final String YIELD_RECORD =
      """
      SELECT calculation_version, settlement_date, clean_price, accrued_interest, dirty_price,
             vwap_price, street_yield_compounding, xirr, xirr_reason, street_yield,
             street_yield_reason, vwap_yield, vwap_yield_reason, computed_at
      FROM securities_data.security_yields
      WHERE isin = :isin AND trade_date = :trade_date AND exchange_name = 'BSE'
      """;

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnlySnapshot;

  /** Creates the source; nothing is read until {@link #read} is called. */
  public JdbcBondDetailSource(
      NamedParameterJdbcOperations jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.readOnlySnapshot = new TransactionTemplate(transactionManager);
    readOnlySnapshot.setReadOnly(true);
    readOnlySnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  }

  /**
   * {@inheritDoc}
   *
   * <p>A failing statement's {@code DataAccessException} reaches the caller; a cash flow without
   * its recording time fails as a {@link DataRetrievalFailureException} naming the column only. A
   * transaction that cannot begin, commit or roll back fails as a {@link
   * DataAccessResourceFailureException}.
   */
  @Override
  public BondDetailFacts read(Isin isin, LocalDate tradeDate) {
    try {
      return Objects.requireNonNull(
          readOnlySnapshot.execute(status -> readInSnapshot(isin, tradeDate)));
    } catch (TransactionException e) {
      throw new DataAccessResourceFailureException("The bond detail transaction failed", e);
    }
  }

  private BondDetailFacts readInSnapshot(Isin isin, LocalDate tradeDate) {
    jdbc.queryForMap(LOCAL_LIMITS, Map.of());
    Map<String, Object> parameters = Map.of("isin", isin.value());
    List<BondDetailFacts> security =
        jdbc.query(
            SECURITY,
            parameters,
            (row, rowNumber) ->
                new BondDetailFacts(
                    row.getObject("allotment_date", LocalDate.class),
                    row.getBigDecimal("original_face_value"),
                    row.getString("asset_coverage_basis"),
                    row.getBigDecimal("asset_coverage_value"),
                    List.of(),
                    List.of(),
                    null));
    List<BondDetailFacts.CollateralAsset> assets =
        jdbc.query(
            COLLATERAL_ASSETS,
            parameters,
            (row, rowNumber) ->
                new BondDetailFacts.CollateralAsset(
                    row.getString("asset_type"),
                    row.getString("collateral_description"),
                    row.getString("remarks")));
    List<StoredCashFlow> cashFlows =
        jdbc.query(
            SCHEDULED_CASH_FLOWS,
            parameters,
            (row, rowNumber) -> {
              OffsetDateTime recordedAt = row.getObject("first_recorded_at", OffsetDateTime.class);
              if (recordedAt == null) {
                throw new DataRetrievalFailureException("Column first_recorded_at has no value");
              }
              return new StoredCashFlow(
                  row.getString("event_type"),
                  row.getObject("due_date", LocalDate.class),
                  row.getObject("record_date", LocalDate.class),
                  row.getBigDecimal("amount_payable"),
                  row.getBigDecimal("new_face_value"),
                  recordedAt.toInstant());
            });
    List<BondYield> yieldRecords =
        jdbc.query(
            YIELD_RECORD,
            Map.of("isin", isin.value(), "trade_date", tradeDate),
            (row, rowNumber) -> yieldRecord(row));
    BondDetailFacts scalars =
        security.isEmpty()
            ? new BondDetailFacts(null, null, null, null, List.of(), List.of(), null)
            : security.getFirst();
    return new BondDetailFacts(
        scalars.allotmentDate(),
        scalars.originalFaceValue(),
        scalars.assetCoverageBasis(),
        scalars.assetCoverage(),
        assets,
        cashFlows,
        yieldRecords.isEmpty() ? null : yieldRecords.getFirst());
  }

  private static BondYield yieldRecord(ResultSet row) throws SQLException {
    String compounding = row.getString("street_yield_compounding");
    OffsetDateTime computedAt = row.getObject("computed_at", OffsetDateTime.class);
    if (computedAt == null) {
      throw new DataRetrievalFailureException("Column computed_at has no value");
    }
    try {
      return new BondYield(
          row.getInt("calculation_version"),
          row.getObject("settlement_date", LocalDate.class),
          row.getBigDecimal("clean_price"),
          row.getBigDecimal("accrued_interest"),
          row.getBigDecimal("dirty_price"),
          row.getBigDecimal("vwap_price"),
          compounding == null ? null : YieldCompounding.valueOf(compounding),
          figure(row, "xirr"),
          figure(row, "street_yield"),
          figure(row, "vwap_yield"),
          computedAt.toInstant());
    } catch (IllegalArgumentException e) {
      throw new DataRetrievalFailureException("A stored yield column has an unknown value", e);
    }
  }

  private static YieldFigure figure(ResultSet row, String column) throws SQLException {
    String reason = row.getString(column + "_reason");
    return new YieldFigure(
        row.getBigDecimal(column), reason == null ? null : YieldReason.valueOf(reason));
  }
}
