package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.VolumeSource;
import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads a volume series' days (LLD section 20.13, decision 0015) with two statements in one
 * read-only {@code REPEATABLE READ} transaction with a 5-second statement timeout. The market days
 * are found one at a time on the {@code (trade_date, exchange_name, isin)} index, so a 12-month
 * window reads about 250 index entries rather than every summary of the window.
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

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnlySnapshot;

  /** Creates the source; nothing is read until {@link #read} is called. */
  public JdbcVolumeSource(
      NamedParameterJdbcOperations jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.readOnlySnapshot = new TransactionTemplate(transactionManager);
    readOnlySnapshot.setReadOnly(true);
    readOnlySnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  }

  /**
   * {@inheritDoc}
   *
   * <p>A failing statement's {@code DataAccessException} reaches the caller; a transaction that
   * cannot begin, commit or roll back fails as a {@link DataAccessResourceFailureException}.
   */
  @Override
  public DailyVolumes read(Set<Isin> isins, LocalDate fromExclusive, LocalDate to) {
    try {
      return Objects.requireNonNull(
          readOnlySnapshot.execute(status -> readInSnapshot(isins, fromExclusive, to)));
    } catch (TransactionException e) {
      throw new DataAccessResourceFailureException("The volume series transaction failed", e);
    }
  }

  private DailyVolumes readInSnapshot(Set<Isin> isins, LocalDate fromExclusive, LocalDate to) {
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
    return new DailyVolumes(marketDays, units);
  }
}
