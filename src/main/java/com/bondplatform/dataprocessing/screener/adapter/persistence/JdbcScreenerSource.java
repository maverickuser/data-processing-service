package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.application.ScreenerSource;
import com.bondplatform.dataprocessing.screener.domain.CurrentRatingRow;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFacts;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSecurityRow;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.Metrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads a screener load with the statements of {@link ScreenerSql}, in one read-only {@code
 * REPEATABLE READ} transaction so all of them see one snapshot (LLD section 20.9). {@code NUMERIC}
 * values are read as {@link BigDecimal} with their stored scale and volumes as exact {@link
 * BigInteger}s. Creating it opens no connection; it reads only when {@link #load} is called.
 */
@Repository
public class JdbcScreenerSource implements ScreenerSource {

  /** The stored former issuer names, in their order (decision 0024). */
  private static final List<String> FORMER_ISSUER_NAME_COLUMNS =
      List.of("former_issuer_name_1", "former_issuer_name_2", "former_issuer_name_3");

  private final NamedParameterJdbcOperations jdbc;
  private final TransactionTemplate readOnlySnapshot;
  private final StoredScheduleRepairs repairs;

  /** Creates the source; nothing is read until {@link #load} is called. */
  public JdbcScreenerSource(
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
   * <p>Inside the transaction it first sets {@code work_mem} to 32 MB and {@code statement_timeout}
   * to 10 seconds locally, then reads the anchor date and, when there is one, the cash flows, the
   * current ratings and the universe. A failing statement rolls the transaction back and its {@code
   * DataAccessException} reaches the caller. A row that cannot be read into its values (a
   * fractional volume, interest dates the schedule refuses, a blank ISIN, a required column without
   * a value) also rolls back, and fails as a {@link DataRetrievalFailureException} that names at
   * most the column, never a stored value. A transaction that cannot begin, commit or roll back
   * fails as a {@link DataAccessResourceFailureException} with its cause.
   */
  @Override
  public ScreenerLoad load(LocalDate asOfDate) {
    try {
      return Objects.requireNonNull(readOnlySnapshot.execute(status -> loadInSnapshot(asOfDate)));
    } catch (TransactionException e) {
      throw new DataAccessResourceFailureException("The screener load transaction failed", e);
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
    List<UniverseRow> universe =
        jdbc.query(
            ScreenerSql.UNIVERSE,
            parameters,
            (row, rowNumber) ->
                universeRow(row, cashFlows.getOrDefault(isin(row), CashFlowFacts.NONE), asOfDate));
    Map<Isin, List<StoredCashFlow>> flows = scheduledFlows(universe);
    List<ScreenerSecurityRow> securities =
        universe.stream().map(row -> row.security(flows)).toList();
    return new ScreenerLoad(anchorDate, securities, currentRatings);
  }

  /** Reads the payments of the bonds whose no-yield rules need them; skipped when none does. */
  private Map<Isin, List<StoredCashFlow>> scheduledFlows(List<UniverseRow> universe) {
    String[] isins =
        universe.stream()
            .filter(UniverseRow::needsFlows)
            .map(row -> row.row().isin().value())
            .toArray(String[]::new);
    Map<Isin, List<StoredCashFlow>> flows = new HashMap<>();
    if (isins.length == 0) {
      return flows;
    }
    jdbc.query(
        ScreenerSql.SCHEDULED_FLOWS,
        new MapSqlParameterSource(ScreenerSql.ISINS, new SqlParameterValue(Types.ARRAY, isins)),
        row -> {
          flows
              .computeIfAbsent(isin(row), key -> new ArrayList<>())
              .add(
                  new StoredCashFlow(
                      row.getString("event_type"),
                      date(row, "due_date"),
                      date(row, "record_date"),
                      row.getBigDecimal("amount_payable"),
                      row.getBigDecimal("new_face_value"),
                      recordedAt(row).toInstant()));
        });
    return flows;
  }

  /** Maps a universe row and, when it shows no yield, the facts its sentence is worded from. */
  private UniverseRow universeRow(ResultSet row, CashFlowFacts cashFlows, LocalDate asOfDate)
      throws SQLException {
    ScreenerSecurityRow security = security(row, cashFlows);
    YieldFigure figure = security.yieldToMaturity();
    YieldReason reason = figure == null ? YieldReason.NOT_YET_COMPUTED : figure.reason();
    if (reason == null) {
      return new UniverseRow(security, null);
    }
    String basis = row.getString("price_basis");
    String source = row.getString("price_basis_source");
    boolean nsdl =
        security.bondName() != null
            || security.issuerName() != null
            || security.redemptionDate() != null
            || row.getString("instrument_type") != null
            || date(row, "allotment_date") != null
            || row.getBoolean("has_scheduled_cash_flow");
    try {
      return new UniverseRow(
          security,
          new NoYieldFacts(
              security.isin(),
              reason,
              List.of(),
              nsdl,
              row.getBoolean("has_dated_cash_flow"),
              date(row, "allotment_date"),
              security.redemptionDate(),
              security.couponRate(),
              row.getString("perpetual_in_nature"),
              security.lastTrade().tradeDate(),
              security.lastTrade().faceValue(),
              date(row, "settlement_date"),
              row.getBigDecimal("clean_price"),
              row.getBigDecimal("dirty_price"),
              basis == null ? null : PriceBasis.valueOf(basis),
              source == null ? null : PriceBasisSource.valueOf(source),
              security.scheduleRepair(),
              asOfDate));
    } catch (IllegalArgumentException e) {
      throw new DataRetrievalFailureException("A price basis column has an unknown value", e);
    }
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

  private ScreenerSecurityRow security(ResultSet row, CashFlowFacts cashFlows) throws SQLException {
    StoredScheduleRepairs.Read stored = repairs.read(isin(row), row.getString("schedule_repair"));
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
            requiredDate(row, "trade_date"),
            row.getBigDecimal("close_price"),
            row.getBigDecimal("face_value"),
            wholeNumber(row, "traded_volume")),
        tradedVolumes(row),
        cashFlows.schedule(),
        stored.unreadable() ? YieldFigure.absent(YieldReason.CALCULATION_ERROR) : yieldFigure(row),
        cashFlows.hasPartialRedemption(),
        row.getString("security_name"),
        row.getString("security_short_name"),
        formerIssuerNames(row),
        row.getString("industry_basic"),
        row.getString("tax_free"),
        row.getString("issuer_cin"),
        stored.repair());
  }

  /** The former issuer names that are set, first to third (decision 0024). */
  private static List<String> formerIssuerNames(ResultSet row) throws SQLException {
    List<String> names = new ArrayList<>(FORMER_ISSUER_NAME_COLUMNS.size());
    for (String column : FORMER_ISSUER_NAME_COLUMNS) {
      String name = row.getString(column);
      if (name != null) {
        names.add(name);
      }
    }
    return names;
  }

  /**
   * Reads the stored XIRR and its reason; both {@code null} is no record, which the row builder
   * turns into {@code NOT_YET_COMPUTED}. The columns' checks refuse a record with neither.
   */
  private static @Nullable YieldFigure yieldFigure(ResultSet row) throws SQLException {
    BigDecimal xirr = row.getBigDecimal("xirr");
    String reason = row.getString("xirr_reason");
    if (xirr == null && reason == null) {
      return null;
    }
    try {
      return new YieldFigure(xirr, reason == null ? null : YieldReason.valueOf(reason));
    } catch (IllegalArgumentException e) {
      throw new DataRetrievalFailureException("Column xirr_reason has an unknown value", e);
    }
  }

  private static TradedVolumes tradedVolumes(ResultSet row) throws SQLException {
    Map<VolumePeriod, BigInteger> sums = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      String column = ScreenerSql.volumeColumn(period);
      BigInteger sum = wholeNumber(row, column);
      if (sum == null) {
        throw missing(column);
      }
      sums.put(period, sum);
    }
    return new TradedVolumes(sums);
  }

  private static CurrentRatingRow rating(ResultSet row) throws SQLException {
    return new CurrentRatingRow(
        row.getString("rating_agency_name"),
        row.getString("rating"),
        date(row, "rating_date"),
        row.getString("outlook"),
        recordedAt(row).toInstant());
  }

  private static CashFlowFacts cashFlowFacts(ResultSet row) throws SQLException {
    int count = row.getInt("interest_date_count");
    List<LocalDate> fromAsOf = dates(row, "dates_from_as_of");
    List<LocalDate> last = dates(row, "last_dates");
    try {
      InterestSchedule schedule = new InterestSchedule(count, fromAsOf, last);
      return new CashFlowFacts(schedule, row.getBoolean("has_partial_redemption"));
    } catch (IllegalArgumentException e) {
      throw new DataRetrievalFailureException("The interest dates of a security were refused", e);
    }
  }

  private static List<LocalDate> dates(ResultSet row, String column) throws SQLException {
    Array array = row.getArray(column);
    if (array == null) {
      throw missing(column);
    }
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
    String isin = row.getString("isin");
    if (isin == null) {
      throw missing("isin");
    }
    try {
      return Isin.of(isin);
    } catch (IllegalArgumentException e) {
      throw new DataRetrievalFailureException("Column isin is not an ISIN", e);
    }
  }

  private static LocalDate requiredDate(ResultSet row, String column) throws SQLException {
    LocalDate date = date(row, column);
    if (date == null) {
      throw missing(column);
    }
    return date;
  }

  private static OffsetDateTime recordedAt(ResultSet row) throws SQLException {
    OffsetDateTime recordedAt = row.getObject("first_recorded_at", OffsetDateTime.class);
    if (recordedAt == null) {
      throw missing("first_recorded_at");
    }
    return recordedAt;
  }

  private static @Nullable LocalDate date(ResultSet row, String column) throws SQLException {
    return row.getObject(column, LocalDate.class);
  }

  /** A stored volume as an exact whole number, or null; the schema allows no fraction. */
  private static @Nullable BigInteger wholeNumber(ResultSet row, String column)
      throws SQLException {
    BigDecimal volume = row.getBigDecimal(column);
    if (volume == null) {
      return null;
    }
    try {
      return volume.toBigIntegerExact();
    } catch (ArithmeticException e) {
      throw new DataRetrievalFailureException("Column " + column + " is not a whole number", e);
    }
  }

  /** The failure of a required column without a value; it names the column only. */
  private static DataRetrievalFailureException missing(String column) {
    return new DataRetrievalFailureException("Column " + column + " has no value");
  }

  /** A universe row, and its no-yield facts still without their payments. */
  private record UniverseRow(ScreenerSecurityRow row, @Nullable NoYieldFacts facts) {

    private static final Set<YieldReason> READ_FLOWS =
        EnumSet.of(
            YieldReason.OUT_OF_RANGE,
            YieldReason.MISSING_FUTURE_AMOUNTS,
            YieldReason.INCONSISTENT_SCHEDULE,
            YieldReason.MATURED);

    boolean needsFlows() {
      return facts != null && READ_FLOWS.contains(facts.reason());
    }

    ScreenerSecurityRow security(Map<Isin, List<StoredCashFlow>> flows) {
      return facts == null
          ? row
          : row.withNoYieldFacts(facts.withCashFlows(flows.getOrDefault(row.isin(), List.of())));
    }
  }

  /** What statement 3 says about one security's cash flows. */
  private record CashFlowFacts(InterestSchedule schedule, boolean hasPartialRedemption) {

    /** A security without interest dates or partial redemptions. */
    static final CashFlowFacts NONE = new CashFlowFacts(InterestSchedule.NONE, false);
  }
}
