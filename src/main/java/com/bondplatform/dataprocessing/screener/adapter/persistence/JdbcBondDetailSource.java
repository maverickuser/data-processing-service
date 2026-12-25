package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.BondDetailSource;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondPageFacts;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.Guarantor;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.YieldCompounding;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads one security's bond details (LLD section 20.12, decision 0014) with five statements on its
 * primary key and {@code isin} columns, in one read-only {@code REPEATABLE READ} transaction with a
 * 5-second statement timeout: the security, its collateral assets, its scheduled cash flows, its
 * yield record (decision 0020) and its guarantees (decision 0024). {@code NUMERIC} values keep
 * their stored scale. Each guarantee becomes a {@link Guarantor} as it is read, so a withheld name,
 * nature or details never leaves this class.
 */
@Repository
public class JdbcBondDetailSource implements BondDetailSource {

  private static final String LOCAL_LIMITS =
      "SELECT set_config('statement_timeout', '5s', true) AS statement_timeout";

  private static final String SECURITY =
      """
      SELECT allotment_date, original_face_value, asset_coverage_basis, asset_coverage_value,
             issuer_cin, issuer_nature, industry_macro, industry_sector, industry, industry_basic,
             issue_mode, subscription_opening_date, subscription_scheduled_closing_date,
             subscription_actual_closing_date, income_tax_section, guarantee_status,
             redemption_type, defaulted_redemption, call_option_dates, call_option_deadline,
             call_option_notice, call_option_price_basis, put_option_dates, put_option_deadline,
             put_option_notice, put_option_price_basis, security_name, issuer_name,
             instrument_type, redemption_date, coupon_rate_value, perpetual_in_nature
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
             street_yield_reason, vwap_yield, vwap_yield_reason, computed_at,
             price_basis, price_basis_source, schedule_repair::text AS schedule_repair
      FROM securities_data.security_yields
      WHERE isin = :isin AND trade_date = :trade_date AND exchange_name = 'BSE'
      """;

  /** Decision 0024: on the unique index, which leads with {@code isin}; in recording order. */
  private static final String GUARANTEES =
      """
      SELECT guaranteed_by, guarantee_nature, other_details, guarantee_percent
      FROM securities_data.security_guarantees
      WHERE isin = :isin
      ORDER BY first_recorded_at, id
      """;

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnlySnapshot;
  private final StoredScheduleRepairs repairs;

  /** Creates the source; nothing is read until {@link #read} is called. */
  public JdbcBondDetailSource(
      NamedParameterJdbcOperations jdbc,
      PlatformTransactionManager transactionManager,
      Metrics metrics) {
    this.jdbc = jdbc;
    this.repairs = new StoredScheduleRepairs(metrics);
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
                    null,
                    page(row),
                    List.of(),
                    null,
                    noYield(row)));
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
    List<YieldRow> yieldRecords =
        jdbc.query(
            YIELD_RECORD,
            Map.of("isin", isin.value(), "trade_date", tradeDate),
            (row, rowNumber) -> {
              StoredScheduleRepairs.Read stored =
                  repairs.read(isin, row.getString("schedule_repair"));
              return new YieldRow(yieldRecord(row, stored.unreadable()), stored.repair());
            });
    List<Guarantor> guarantors =
        jdbc.query(
            GUARANTEES,
            parameters,
            (row, rowNumber) ->
                Guarantor.of(
                    row.getString("guaranteed_by"),
                    row.getString("guarantee_nature"),
                    row.getString("other_details"),
                    row.getBigDecimal("guarantee_percent")));
    BondDetailFacts scalars =
        security.isEmpty()
            ? new BondDetailFacts(
                null,
                null,
                null,
                null,
                List.of(),
                List.of(),
                null,
                BondPageFacts.NONE,
                List.of(),
                null)
            : security.getFirst();
    return new BondDetailFacts(
        scalars.allotmentDate(),
        scalars.originalFaceValue(),
        scalars.assetCoverageBasis(),
        scalars.assetCoverage(),
        assets,
        cashFlows,
        yieldRecords.isEmpty() ? null : yieldRecords.getFirst().figures(),
        scalars.page(),
        guarantors,
        yieldRecords.isEmpty() ? null : yieldRecords.getFirst().repair(),
        scalars.noYield());
  }

  /** Reads the stored bond page fields of decision 0022 from the security's row. */
  private static BondDetailFacts.NoYieldSecurity noYield(ResultSet row) throws SQLException {
    LocalDate redemption = row.getObject("redemption_date", LocalDate.class);
    boolean nsdl =
        redemption != null
            || row.getString("security_name") != null
            || row.getString("issuer_name") != null
            || row.getString("instrument_type") != null
            || row.getObject("allotment_date", LocalDate.class) != null;
    return new BondDetailFacts.NoYieldSecurity(
        nsdl,
        redemption,
        row.getBigDecimal("coupon_rate_value"),
        row.getString("perpetual_in_nature"));
  }

  /** Maps the security's bond page facts. */
  private static BondPageFacts page(ResultSet row) throws SQLException {
    return new BondPageFacts(
        row.getString("issuer_cin"),
        row.getString("issuer_nature"),
        new BondDetail.IndustryLevels(
            row.getString("industry_macro"),
            row.getString("industry_sector"),
            row.getString("industry"),
            row.getString("industry_basic")),
        new BondDetail.Issue(
            row.getString("issue_mode"),
            row.getObject("subscription_opening_date", LocalDate.class),
            row.getObject("subscription_scheduled_closing_date", LocalDate.class),
            row.getObject("subscription_actual_closing_date", LocalDate.class)),
        row.getString("income_tax_section"),
        row.getString("guarantee_status"),
        row.getString("redemption_type"),
        row.getString("defaulted_redemption"),
        option(row, "call_option_"),
        option(row, "put_option_"));
  }

  private static BondPageFacts.StoredOption option(ResultSet row, String prefix)
      throws SQLException {
    return new BondPageFacts.StoredOption(
        row.getString(prefix + "dates"),
        row.getString(prefix + "deadline"),
        row.getString(prefix + "notice"),
        row.getString(prefix + "price_basis"));
  }

  private static BondYield yieldRecord(ResultSet row, boolean unreadableRepair)
      throws SQLException {
    YieldFigure error = YieldFigure.absent(YieldReason.CALCULATION_ERROR);
    String compounding = row.getString("street_yield_compounding");
    String basis = row.getString("price_basis");
    String basisSource = row.getString("price_basis_source");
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
          basis == null ? null : PriceBasis.valueOf(basis),
          basisSource == null ? null : PriceBasisSource.valueOf(basisSource),
          unreadableRepair ? error : figure(row, "xirr"),
          unreadableRepair ? error : figure(row, "street_yield"),
          unreadableRepair ? error : figure(row, "vwap_yield"),
          computedAt.toInstant());
    } catch (IllegalArgumentException e) {
      throw new DataRetrievalFailureException("A stored yield column has an unknown value", e);
    }
  }

  /** The stored yield record and the schedule repair stored with it. */
  private record YieldRow(BondYield figures, @Nullable ScheduleRepair repair) {}

  private static YieldFigure figure(ResultSet row, String column) throws SQLException {
    String reason = row.getString(column + "_reason");
    return new YieldFigure(
        row.getBigDecimal(column), reason == null ? null : YieldReason.valueOf(reason));
  }
}
