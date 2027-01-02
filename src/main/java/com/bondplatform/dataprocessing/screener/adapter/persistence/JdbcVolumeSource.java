package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.VolumeSource;
import com.bondplatform.dataprocessing.screener.domain.DailyTrade;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.VolumeRead;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads a volume series' days (LLD section 20.13, decision 0015) with two statements, and a third
 * for the bond whose trading chart is asked for (decision 0045), in one read-only {@code REPEATABLE
 * READ} transaction with a 5-second statement timeout. The market days are found one at a time on
 * the {@code (trade_date, exchange_name, isin)} index, so a 12-month window reads about 250 index
 * entries rather than every summary of the window.
 */
@Repository
public class JdbcVolumeSource implements VolumeSource {

  private static final String LOCAL_LIMITS =
      "SELECT set_config('statement_timeout', '5s', true) AS statement_timeout";

  private static final String MARKET_DAYS =
      """
      WITH RECURSIVE market_day (trade_date) AS (
        SELECT min(trade_date)
        FROM securities_data.security_daily_market_summaries
        WHERE exchange_name = 'BSE' AND trade_date > :fromExclusive AND trade_date <= :to
        UNION ALL
        SELECT (
          SELECT min(summary.trade_date)
          FROM securities_data.security_daily_market_summaries summary
          WHERE summary.exchange_name = 'BSE'
            AND summary.trade_date > market_day.trade_date
            AND summary.trade_date <= :to)
        FROM market_day
        WHERE market_day.trade_date IS NOT NULL
      )
      SELECT trade_date FROM market_day WHERE trade_date IS NOT NULL ORDER BY trade_date
      """;

  private static final String UNITS_BY_DAY =
      """
      SELECT trade_date, sum(traded_volume) AS units
      FROM securities_data.security_daily_market_summaries
      WHERE isin = ANY(:isins)
        AND exchange_name = 'BSE'
        AND trade_date > :fromExclusive AND trade_date <= :to
        AND traded_volume IS NOT NULL
      GROUP BY trade_date
      """;

  /** Calculation version 1 decided no price basis; a rollback can leave a stale one beside it. */
  private static final int VERSION_WITHOUT_BASIS = 1;

  /** One bond's rows only, each with its yield record found on that table's primary key. */
  static final String DAILY_TRADES =
      """
      SELECT summary.trade_date, summary.close_price, summary.number_of_trades, summary.turnover,
             yields.calculation_version, yields.xirr, yields.xirr_reason, yields.price_basis,
             yields.price_basis_source, yields.schedule_repair::text AS schedule_repair
      FROM securities_data.security_daily_market_summaries summary
      LEFT JOIN securities_data.security_yields yields
        ON yields.isin = summary.isin
        AND yields.trade_date = summary.trade_date
        AND yields.exchange_name = summary.exchange_name
      WHERE summary.isin = :detailed
        AND summary.exchange_name = 'BSE'
        AND summary.trade_date > :fromExclusive AND summary.trade_date <= :to
      """;

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnlySnapshot;
  private final StoredScheduleRepairs repairs;

  /** Creates the source; nothing is read until {@link #read} is called. */
  public JdbcVolumeSource(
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
   * <p>A failing statement's {@code DataAccessException} reaches the caller; a stored yield column
   * with an unknown value fails as a {@link DataRetrievalFailureException} naming the bond and
   * trade date but never the value, and a transaction that cannot begin, commit or roll back as a
   * {@link DataAccessResourceFailureException}. An unreadable stored schedule repair fails nothing:
   * its date's yield is {@code CALCULATION_ERROR}, and the read logs and counts such dates once.
   */
  @Override
  public VolumeRead read(
      Set<Isin> isins, LocalDate fromExclusive, LocalDate to, @Nullable Isin detailed) {
    try {
      return Objects.requireNonNull(
          readOnlySnapshot.execute(status -> readInSnapshot(isins, fromExclusive, to, detailed)));
    } catch (TransactionException e) {
      throw new DataAccessResourceFailureException("The volume series transaction failed", e);
    }
  }

  private VolumeRead readInSnapshot(
      Set<Isin> isins, LocalDate fromExclusive, LocalDate to, @Nullable Isin detailed) {
    jdbc.queryForMap(LOCAL_LIMITS, Map.of());
    MapSqlParameterSource window =
        new MapSqlParameterSource()
            .addValue("fromExclusive", fromExclusive)
            .addValue("to", to)
            .addValue("isins", isins.stream().map(Isin::value).sorted().toArray(String[]::new));
    List<LocalDate> marketDays =
        jdbc.query(
            MARKET_DAYS,
            window,
            (row, rowNumber) ->
                Objects.requireNonNull(row.getObject("trade_date", LocalDate.class)));
    Map<LocalDate, BigInteger> units = new HashMap<>();
    jdbc.query(
        UNITS_BY_DAY,
        window,
        row -> {
          units.put(
              Objects.requireNonNull(row.getObject("trade_date", LocalDate.class)),
              Objects.requireNonNull(row.getBigDecimal("units")).toBigIntegerExact());
        });
    return new VolumeRead(
        new DailyVolumes(marketDays, units),
        detailed == null ? Map.of() : trades(detailed, fromExclusive, to));
  }

  /** Reads one bond's trading per trade date and reports its unreadable schedule repairs once. */
  private Map<LocalDate, DailyTrade> trades(Isin isin, LocalDate fromExclusive, LocalDate to) {
    List<TradeRow> rows =
        jdbc.query(
            DAILY_TRADES,
            Map.of("detailed", isin.value(), "fromExclusive", fromExclusive, "to", to),
            (row, rowNumber) -> tradeRow(isin, row));
    repairs.reportUnreadable(isin, (int) rows.stream().filter(TradeRow::unreadableRepair).count());
    return rows.stream().collect(Collectors.toUnmodifiableMap(TradeRow::date, TradeRow::trade));
  }

  private TradeRow tradeRow(Isin isin, ResultSet row) throws SQLException {
    LocalDate date = Objects.requireNonNull(row.getObject("trade_date", LocalDate.class));
    boolean unreadable = repairs.readUnreported(row.getString("schedule_repair")).unreadable();
    BigDecimal numberOfTrades = row.getBigDecimal("number_of_trades");
    boolean withoutBasis = row.getInt("calculation_version") == VERSION_WITHOUT_BASIS;
    String basis = withoutBasis ? null : row.getString("price_basis");
    String basisSource = withoutBasis ? null : row.getString("price_basis_source");
    try {
      return new TradeRow(
          date,
          new DailyTrade(
              row.getBigDecimal("close_price"),
              numberOfTrades == null ? null : numberOfTrades.toBigIntegerExact(),
              row.getBigDecimal("turnover"),
              unreadable ? YieldFigure.absent(YieldReason.CALCULATION_ERROR) : xirr(row),
              basis == null ? null : PriceBasis.valueOf(basis),
              basisSource == null ? null : PriceBasisSource.valueOf(basisSource)),
          unreadable);
    } catch (IllegalArgumentException e) {
      // No cause: its message quotes the stored value, and the handler logs the whole chain
      throw new DataRetrievalFailureException(
          "A stored yield column has an unknown value, isin=%s, tradeDate=%s"
              .formatted(isin.value(), date));
    }
  }

  /** The stored yield; a stored record always has a value or a reason, so neither is no record. */
  private static YieldFigure xirr(ResultSet row) throws SQLException {
    BigDecimal value = row.getBigDecimal("xirr");
    String reason = row.getString("xirr_reason");
    if (value == null && reason == null) {
      return YieldFigure.absent(YieldReason.NOT_YET_COMPUTED);
    }
    return new YieldFigure(value, reason == null ? null : YieldReason.valueOf(reason));
  }

  /** One trade date's stored trading, and whether its schedule repair could not be read. */
  private record TradeRow(LocalDate date, DailyTrade trade, boolean unreadableRepair) {}
}
