package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.domain.CurrentRatingRow;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSecurityRow;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads a screener load with the statements of {@link ScreenerSql}, in one read-only {@code
 * REPEATABLE READ} transaction so all of them see one snapshot (LLD section 20.9). {@code NUMERIC}
 * values are read as {@link BigDecimal} with their stored scale and volumes as exact {@link
 * BigInteger}s. Creating it opens no connection; it reads only when {@link #load} is called.
 */
@Repository
public class JdbcScreenerSource implements ScreenerSource {

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnlySnapshot;

  /** Creates the source; nothing is read until {@link #load} is called. */
  public JdbcScreenerSource(
      NamedParameterJdbcOperations jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.readOnlySnapshot = new TransactionTemplate(transactionManager);
    readOnlySnapshot.setReadOnly(true);
    readOnlySnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  }

  /**
   * {@inheritDoc}
   *
   * <p>Inside the transaction it first sets {@code work_mem} to 32 MB and {@code statement_timeout}
   * to 10 seconds locally, then reads the anchor date and, when there is one, the cash flows, the
   * current ratings and the universe. A failing statement rolls the transaction back and its {@code
   * DataAccessException} reaches the caller. A row that cannot be read into its values (a
   * fractional volume, dates the interest schedule refuses, a blank ISIN, a missing required value)
   * also rolls back, and fails as a {@link DataRetrievalFailureException} that keeps the cause and
   * names no stored value.
   */
  @Override
  public ScreenerLoad load(LocalDate asOfDate) {
    try {
      return Objects.requireNonNull(readOnlySnapshot.execute(status -> loadInSnapshot(asOfDate)));
    } catch (ArithmeticException | IllegalArgumentException | NullPointerException e) {
      throw new DataRetrievalFailureException("A screener load row could not be read", e);
    }
  }

  private ScreenerLoad loadInSnapshot(LocalDate asOfDate) {
    jdbc.queryForMap(ScreenerSql.LOCAL_LIMITS, Map.of());
    LocalDate anchorDate = jdbc.queryForObject(ScreenerSql.ANCHOR, Map.of(), LocalDate.class);
    if (anchorDate == null) {
      return ScreenerLoad.NO_ANCHOR;
    }
    MapSqlParameterSource parameters = parameters(anchorDate, asOfDate);
    // Cash flows are read before the universe so that each universe row is complete as it is
    // mapped; the snapshot makes the order invisible.
    Map<Isin, CashFlowFacts> cashFlows = new HashMap<>();
    jdbc.query(
        ScreenerSql.CASH_FLOWS,
        parameters,
        row -> {
          cashFlows.put(isin(row), cashFlowFacts(row));
        });
    Map<Isin, List<CurrentRatingRow>> currentRatings = new LinkedHashMap<>();
    jdbc.query(
        ScreenerSql.CURRENT_RATINGS,
        parameters,
        row -> {
          currentRatings.computeIfAbsent(isin(row), key -> new ArrayList<>()).add(rating(row));
        });
    List<ScreenerSecurityRow> securities =
        jdbc.query(
            ScreenerSql.UNIVERSE,
            parameters,
            (row, rowNumber) ->
                security(row, cashFlows.getOrDefault(isin(row), CashFlowFacts.NONE)));
    return new ScreenerLoad(anchorDate, securities, currentRatings);
  }

  /** Binds the anchor date, the universe start, every period's window start and the as-of date. */
  private static MapSqlParameterSource parameters(LocalDate anchorDate, LocalDate asOfDate) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue(ScreenerSql.ANCHOR_DATE, anchorDate)
            .addValue(
                ScreenerSql.UNIVERSE_START,
                VolumePeriod.TWELVE_MONTHS.windowStartExclusive(anchorDate))
            .addValue(ScreenerSql.AS_OF_DATE, asOfDate);
    for (VolumePeriod period : VolumePeriod.values()) {
      parameters.addValue(
          ScreenerSql.windowStartParameter(period), period.windowStartExclusive(anchorDate));
    }
    return parameters;
  }

  private static ScreenerSecurityRow security(ResultSet row, CashFlowFacts cashFlows)
      throws SQLException {
    return new ScreenerSecurityRow(
        isin(row),
        row.getString("issuer_name"),
        row.getString("security_code"),
        row.getBigDecimal("coupon_rate_value"),
        date(row, "redemption_date"),
        row.getString("issuer_ownership_type"),
        row.getString("collateral_status"),
        row.getString("seniority_repayment"),
        new LastTrade(
            Objects.requireNonNull(date(row, "trade_date")),
            row.getBigDecimal("close_price"),
            row.getBigDecimal("face_value"),
            wholeNumber(row.getBigDecimal("traded_volume"))),
        tradedVolumes(row),
        cashFlows.schedule(),
        cashFlows.hasPartialRedemption());
  }

  private static TradedVolumes tradedVolumes(ResultSet row) throws SQLException {
    Map<VolumePeriod, BigInteger> sums = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      sums.put(
          period,
          Objects.requireNonNull(wholeNumber(row.getBigDecimal(ScreenerSql.volumeColumn(period)))));
    }
    return new TradedVolumes(sums);
  }

  private static CurrentRatingRow rating(ResultSet row) throws SQLException {
    return new CurrentRatingRow(
        row.getString("rating_agency_name"),
        row.getString("rating"),
        date(row, "rating_date"),
        row.getString("outlook"),
        row.getObject("first_recorded_at", OffsetDateTime.class).toInstant());
  }

  private static CashFlowFacts cashFlowFacts(ResultSet row) throws SQLException {
    InterestSchedule schedule =
        new InterestSchedule(
            row.getInt("interest_date_count"),
            dates(row, "dates_from_as_of"),
            dates(row, "last_dates"));
    return new CashFlowFacts(schedule, row.getBoolean("has_partial_redemption"));
  }

  private static List<LocalDate> dates(ResultSet row, String column) throws SQLException {
    Array array = row.getArray(column);
    try {
      List<LocalDate> dates = new ArrayList<>();
      for (Object date : (Object[]) array.getArray()) {
        dates.add(((Date) date).toLocalDate());
      }
      return dates;
    } finally {
      array.free();
    }
  }

  private static Isin isin(ResultSet row) throws SQLException {
    return Isin.of(row.getString("isin"));
  }

  private static @Nullable LocalDate date(ResultSet row, String column) throws SQLException {
    return row.getObject(column, LocalDate.class);
  }

  /** A stored volume as an exact whole number; the schema allows no fraction. */
  private static @Nullable BigInteger wholeNumber(@Nullable BigDecimal volume) {
    return volume == null ? null : volume.toBigIntegerExact();
  }

  /** What statement 3 says about one security's cash flows. */
  private record CashFlowFacts(InterestSchedule schedule, boolean hasPartialRedemption) {

    /** A security without interest dates or partial redemptions. */
    static final CashFlowFacts NONE = new CashFlowFacts(InterestSchedule.NONE, false);
  }
}
