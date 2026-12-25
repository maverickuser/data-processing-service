package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.screener.domain.CurrentRatingRow;
import com.bondplatform.dataprocessing.screener.domain.InterestSchedule;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerSecurityRow;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Test case U-SCR-10: the screener load runs its statements in one read-only {@code REPEATABLE
 * READ} transaction with bound parameters only, sets its limits locally, and maps {@code NUMERIC}
 * values exactly (LLD sections 20.9 and 20.11).
 */
class JdbcScreenerSourceTest {

  private static final LocalDate ANCHOR = LocalDate.parse("2026-03-31");
  private static final LocalDate AS_OF = LocalDate.parse("2026-04-02");
  private static final String ISIN = "INE831R08076";
  private static final OffsetDateTime RECORDED =
      OffsetDateTime.of(2026, 1, 5, 9, 30, 0, 0, ZoneOffset.UTC);

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
  private final TransactionStatus status = new SimpleTransactionStatus();
  private final ResultSet universeRow = mock(ResultSet.class);
  private final JdbcScreenerSource source =
      new JdbcScreenerSource(jdbc, transactions, new RecordedMetrics());

  @Test
  void creatingTheSourceReadsNothing() {
    verifyNoInteractions(jdbc, transactions);
  }

  @Test
  void loadsInOneReadOnlyRepeatableReadTransactionWithLocalLimitsFirst() throws SQLException {
    stubFullLoad();

    source.load(AS_OF);

    ArgumentCaptor<TransactionDefinition> definition =
        ArgumentCaptor.forClass(TransactionDefinition.class);
    verify(transactions).getTransaction(definition.capture());
    assertThat(definition.getValue().isReadOnly()).isTrue();
    assertThat(definition.getValue().getIsolationLevel())
        .isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    verify(transactions).commit(status);
    InOrder order = inOrder(transactions, jdbc);
    order.verify(transactions).getTransaction(any());
    order.verify(jdbc).queryForMap(ScreenerSql.LOCAL_LIMITS, Map.of());
    order.verify(jdbc).queryForObject(eq(ScreenerSql.ANCHOR), anyMap(), eq(LocalDate.class));
    order
        .verify(jdbc)
        .query(
            eq(ScreenerSql.CASH_FLOWS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));
    order
        .verify(jdbc)
        .query(
            eq(ScreenerSql.CURRENT_RATINGS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));
    order
        .verify(jdbc)
        .query(eq(ScreenerSql.UNIVERSE), any(SqlParameterSource.class), any(RowMapper.class));
    order.verify(transactions).commit(status);
    assertThat(ScreenerSql.LOCAL_LIMITS)
        .contains("set_config('work_mem', '32MB', true)")
        .contains("set_config('statement_timeout', '10s', true)");
  }

  @Test
  void bindsTheAnchorUniverseStartEveryWindowStartAndTheAsOfDate() throws SQLException {
    stubFullLoad();

    source.load(AS_OF);

    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc).query(eq(ScreenerSql.UNIVERSE), bound.capture(), any(RowMapper.class));
    MapSqlParameterSource parameters = (MapSqlParameterSource) bound.getValue();
    assertThat(parameters.getValue("anchor_date")).isEqualTo(ANCHOR);
    assertThat(parameters.getValue("universe_start")).isEqualTo(LocalDate.parse("2025-03-31"));
    assertThat(parameters.getValue("as_of_date")).isEqualTo(AS_OF);
    assertThat(parameters.getValue("start_1d")).isEqualTo(LocalDate.parse("2026-03-30"));
    assertThat(parameters.getValue("start_1w")).isEqualTo(LocalDate.parse("2026-03-24"));
    assertThat(parameters.getValue("start_1m")).isEqualTo(LocalDate.parse("2026-02-28"));
    for (VolumePeriod period : VolumePeriod.values()) {
      assertThat(parameters.getValue(ScreenerSql.windowStartParameter(period)))
          .as(period.wireName())
          .isEqualTo(period.windowStartExclusive(ANCHOR));
      assertThat(ScreenerSql.UNIVERSE)
          .contains("FILTER (WHERE d.trade_date > :" + ScreenerSql.windowStartParameter(period))
          .contains("AS " + ScreenerSql.volumeColumn(period));
    }
    assertThat(parameters.getParameterNames()).hasSize(3 + VolumePeriod.values().length);
    verify(jdbc).query(eq(ScreenerSql.CASH_FLOWS), eq(parameters), any(RowCallbackHandler.class));
    verify(jdbc)
        .query(eq(ScreenerSql.CURRENT_RATINGS), eq(parameters), any(RowCallbackHandler.class));
  }

  /**
   * I-SCR-15a found that grouping the whole window lets the planner scan summaries sequentially;
   * the universe must read each security's summaries through a lateral range read instead.
   */
  @Test
  void universeReadsSummariesPerSecurityWithLateralRangeReads() {
    String universe = ScreenerSql.UNIVERSE.strip().replaceAll("\\s+", " ");

    assertThat(universe)
        .contains(
            "FROM securities_data.securities s CROSS JOIN LATERAL ( SELECT count(*) AS summaries,")
        .contains(
            "FROM securities_data.security_daily_market_summaries d WHERE d.isin = s.isin"
                + " AND d.exchange_name = 'BSE' AND d.trade_date > :universe_start"
                + " AND d.trade_date <= :anchor_date ) volumes")
        .contains("WHERE l.isin = s.isin AND l.exchange_name = 'BSE'")
        .contains("WHERE volumes.summaries > 0")
        .doesNotContainIgnoringCase("GROUP BY");
  }

  @Test
  void statementsUseOnlyBoundValuesAndNoDateArithmetic() {
    for (String sql :
        List.of(
            ScreenerSql.ANCHOR,
            ScreenerSql.UNIVERSE,
            ScreenerSql.CURRENT_RATINGS,
            ScreenerSql.CASH_FLOWS)) {
      assertThat(sql)
          .doesNotContainIgnoringCase("interval")
          .doesNotContainIgnoringCase("now()")
          .doesNotContainIgnoringCase("current_date")
          .doesNotContain("%");
    }
    assertThat(ScreenerSql.CURRENT_RATINGS)
        .contains("DISTINCT ON (r.isin, r.rating_agency_name)")
        .contains("r.source_category = 'CURRENT'");
    assertThat(ScreenerSql.CURRENT_RATINGS.strip().replaceAll("\\s+", " "))
        .as("the order ends with the ascending id tie-break")
        .endsWith(
            "ORDER BY r.isin, r.rating_agency_name, r.rating_date DESC NULLS LAST,"
                + " r.first_recorded_at DESC, r.id");
    assertThat(ScreenerSql.CASH_FLOWS)
        .contains("upper(btrim(c.event_type)) = 'INTEREST' AND c.due_date IS NOT NULL")
        .contains("upper(btrim(c.event_type)) = 'PARTIAL REDEMPTION'")
        .contains("SELECT DISTINCT c.due_date")
        .contains("p.due_date <= :as_of_date");
  }

  @Test
  void withoutAnAnchorNothingElseIsRead() {
    when(transactions.getTransaction(any())).thenReturn(status);

    ScreenerLoad load = source.load(AS_OF);

    assertThat(load).isEqualTo(ScreenerLoad.NO_ANCHOR);
    verify(jdbc).queryForMap(ScreenerSql.LOCAL_LIMITS, Map.of());
    verify(jdbc, never())
        .query(any(String.class), any(SqlParameterSource.class), any(RowMapper.class));
    verify(jdbc, never())
        .query(any(String.class), any(SqlParameterSource.class), any(RowCallbackHandler.class));
    verify(transactions).commit(status);
  }

  @Test
  void mapsNumericsExactlyAndKeepsNulls() throws SQLException {
    stubFullLoad();

    ScreenerLoad load = source.load(AS_OF);

    assertThat(load.anchorDate()).isEqualTo(ANCHOR);
    ScreenerSecurityRow row = load.securities().getFirst();
    assertThat(row.isin()).isEqualTo(Isin.of(ISIN));
    assertThat(row.issuerName()).isEqualTo("ABHFL");
    assertThat(row.bseScripCode()).isEqualTo("975321");
    // Decision 0024 (task D-4b1): the texts as stored; former names set, in order, without nulls
    assertThat(row.bondName()).isEqualTo("ABHFL 8.94 NCD 08JN29");
    assertThat(row.bseShortName()).isEqualTo("ABHFL8.94");
    assertThat(row.formerIssuerNames()).containsExactly("FIRST NAME", " THIRD NAME ");
    assertThat(row.industry()).isEqualTo("Housing Finance Company");
    assertThat(row.taxFree()).isEqualTo("No");
    assertThat(row.issuerCin()).isEqualTo("U65922MH2008PLC000001");
    assertThat(row.couponRate()).isEqualTo(new BigDecimal("8.9400"));
    assertThat(row.redemptionDate()).isEqualTo(LocalDate.parse("2029-06-08"));
    assertThat(row.issuerOwnershipType()).isEqualTo("Non PSU");
    assertThat(row.collateralStatus()).isEqualTo("Secured");
    assertThat(row.seniorityRepayment()).isNull();
    assertThat(row.lastTrade())
        .isEqualTo(
            new LastTrade(
                ANCHOR, null, new BigDecimal("1000.00"), new BigInteger("12345678901234567890")));
    for (VolumePeriod period : VolumePeriod.values()) {
      assertThat(row.tradedVolumes().forPeriod(period))
          .isEqualTo(BigInteger.valueOf(period.windowStartExclusive(ANCHOR).toEpochDay()));
    }
    assertThat(row.interestSchedule())
        .isEqualTo(
            new InterestSchedule(
                2,
                List.of(LocalDate.parse("2025-06-08"), LocalDate.parse("2026-06-08")),
                List.of(LocalDate.parse("2028-06-08"), LocalDate.parse("2029-06-08"))));
    assertThat(row.hasPartialRedemption()).isTrue();
    assertThat(load.currentRatingsOf(Isin.of(ISIN)))
        .containsExactly(
            new CurrentRatingRow(
                "CRISIL", "AA+", LocalDate.parse("2025-06-01"), "Stable", RECORDED.toInstant()),
            new CurrentRatingRow(null, "A", null, null, RECORDED.toInstant()));
  }

  @Test
  void universeRowWithoutCashFlowsHasNone() throws SQLException {
    stubFullLoad();
    doAnswer(invocation -> null)
        .when(jdbc)
        .query(
            eq(ScreenerSql.CASH_FLOWS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));

    ScreenerSecurityRow row = source.load(AS_OF).securities().getFirst();

    assertThat(row.interestSchedule()).isEqualTo(InterestSchedule.NONE);
    assertThat(row.hasPartialRedemption()).isFalse();
  }

  @Test
  void failingStatementRollsBackAndReachesTheCaller() {
    when(transactions.getTransaction(any())).thenReturn(status);
    when(jdbc.queryForObject(eq(ScreenerSql.ANCHOR), anyMap(), eq(LocalDate.class)))
        .thenThrow(new QueryTimeoutException("canceling statement due to statement timeout"));

    assertThatThrownBy(() -> source.load(AS_OF)).isInstanceOf(QueryTimeoutException.class);
    verify(transactions).rollback(status);
    verify(transactions, never()).commit(any());
  }

  @Test
  void fractionalVolumeIsRefusedRatherThanRounded() throws SQLException {
    stubFullLoad();
    when(universeRow.getBigDecimal("volume_1d")).thenReturn(new BigDecimal("1.5"));

    assertMappingFailure("Column volume_1d is not a whole number", ArithmeticException.class);
  }

  @Test
  void interestDatesTheScheduleRefusesFailAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    ResultSet duplicated = cashFlowRow();
    when(duplicated.getInt("interest_date_count")).thenReturn(1);
    doAnswer(
            invocation -> {
              invocation.<RowCallbackHandler>getArgument(2).processRow(duplicated);
              return null;
            })
        .when(jdbc)
        .query(
            eq(ScreenerSql.CASH_FLOWS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));

    assertMappingFailure(
        "The interest dates of a security were refused", IllegalArgumentException.class);
  }

  @Test
  void blankIsinFailsAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    when(universeRow.getString("isin")).thenReturn(" ");

    assertMappingFailure("Column isin is not an ISIN", IllegalArgumentException.class);
  }

  @Test
  void missingLatestTradeDateFailsAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    when(universeRow.getObject("trade_date", LocalDate.class)).thenReturn(null);

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage("Column trade_date has no value")
        .hasNoCause();
    verify(transactions).rollback(status);
  }

  @Test
  void missingVolumeSumFailsAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    when(universeRow.getBigDecimal("volume_12m")).thenReturn(null);

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage("Column volume_12m has no value");
  }

  @Test
  void missingIsinFailsAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    when(universeRow.getString("isin")).thenReturn(null);

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage("Column isin has no value");
  }

  @Test
  void programmingErrorsAreNotRelabelledAsBadData() {
    when(transactions.getTransaction(any())).thenReturn(status);
    when(jdbc.queryForMap(ScreenerSql.LOCAL_LIMITS, Map.of()))
        .thenThrow(new NullPointerException("a bug, not a row"));

    assertThatThrownBy(() -> source.load(AS_OF)).isExactlyInstanceOf(NullPointerException.class);
    verify(transactions).rollback(status);
  }

  @Test
  void transactionThatCannotBeginFailsAsResourceFailure() {
    CannotCreateTransactionException unreachable =
        new CannotCreateTransactionException("Could not open JDBC Connection");
    when(transactions.getTransaction(any())).thenThrow(unreachable);

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataAccessResourceFailureException.class)
        .hasMessage("The screener load transaction failed")
        .hasCause(unreachable);
    verifyNoInteractions(jdbc);
  }

  @Test
  void failingCommitFailsAsResourceFailure() throws SQLException {
    stubFullLoad();
    TransactionSystemException commitFailed = new TransactionSystemException("commit failed");
    doThrow(commitFailed).when(transactions).commit(status);

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataAccessResourceFailureException.class)
        .hasCause(commitFailed);
  }

  @Test
  void failingRollbackFailsAsResourceFailure() {
    when(transactions.getTransaction(any())).thenReturn(status);
    when(jdbc.queryForObject(eq(ScreenerSql.ANCHOR), anyMap(), eq(LocalDate.class)))
        .thenThrow(new QueryTimeoutException("canceling statement due to statement timeout"));
    TransactionSystemException rollbackFailed = new TransactionSystemException("rollback failed");
    doThrow(rollbackFailed).when(transactions).rollback(status);

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataAccessResourceFailureException.class)
        .hasCause(rollbackFailed);
  }

  @Test
  void missingRecordingTimeFailsAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    ResultSet undated = ratingRow();
    when(undated.getObject("first_recorded_at", OffsetDateTime.class)).thenReturn(null);
    doAnswer(
            invocation -> {
              invocation.<RowCallbackHandler>getArgument(2).processRow(undated);
              return null;
            })
        .when(jdbc)
        .query(
            eq(ScreenerSql.CURRENT_RATINGS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage("Column first_recorded_at has no value");
  }

  @Test
  void missingDateArrayFailsAsRetrievalFailure() throws SQLException {
    stubFullLoad();
    ResultSet withoutDates = cashFlowRow();
    when(withoutDates.getArray("last_dates")).thenReturn(null);
    doAnswer(
            invocation -> {
              invocation.<RowCallbackHandler>getArgument(2).processRow(withoutDates);
              return null;
            })
        .when(jdbc)
        .query(
            eq(ScreenerSql.CASH_FLOWS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));

    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage("Column last_dates has no value");
  }

  /** The load fails as a retrieval failure naming at most the column, keeping the cause. */
  private void assertMappingFailure(String message, Class<? extends RuntimeException> cause) {
    assertThatThrownBy(() -> source.load(AS_OF))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage(message)
        .cause()
        .isInstanceOf(cause);
    verify(transactions).rollback(status);
    verify(transactions, never()).commit(any());
  }

  private void stubFullLoad() throws SQLException {
    when(transactions.getTransaction(any())).thenReturn(status);
    when(jdbc.queryForObject(eq(ScreenerSql.ANCHOR), anyMap(), eq(LocalDate.class)))
        .thenReturn(ANCHOR);
    ResultSet cashFlowRow = cashFlowRow();
    doAnswer(
            invocation -> {
              invocation.<RowCallbackHandler>getArgument(2).processRow(cashFlowRow);
              return null;
            })
        .when(jdbc)
        .query(
            eq(ScreenerSql.CASH_FLOWS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));
    ResultSet ratingRow = ratingRow();
    doAnswer(
            invocation -> {
              RowCallbackHandler handler = invocation.getArgument(2);
              handler.processRow(ratingRow);
              handler.processRow(ratingRow);
              return null;
            })
        .when(jdbc)
        .query(
            eq(ScreenerSql.CURRENT_RATINGS),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));
    stubUniverseRow();
    when(jdbc.query(eq(ScreenerSql.UNIVERSE), any(SqlParameterSource.class), any(RowMapper.class)))
        .thenAnswer(
            invocation -> List.of(invocation.<RowMapper<?>>getArgument(2).mapRow(universeRow, 0)));
  }

  private void stubUniverseRow() throws SQLException {
    when(universeRow.getString("isin")).thenReturn(ISIN);
    when(universeRow.getString("issuer_name")).thenReturn("ABHFL");
    when(universeRow.getString("security_code")).thenReturn("975321");
    when(universeRow.getBigDecimal("coupon_rate_value")).thenReturn(new BigDecimal("8.9400"));
    when(universeRow.getObject("redemption_date", LocalDate.class))
        .thenReturn(LocalDate.parse("2029-06-08"));
    when(universeRow.getString("issuer_ownership_type")).thenReturn("Non PSU");
    when(universeRow.getString("collateral_status")).thenReturn("Secured");
    when(universeRow.getString("security_name")).thenReturn("ABHFL 8.94 NCD 08JN29");
    when(universeRow.getString("security_short_name")).thenReturn("ABHFL8.94");
    when(universeRow.getString("former_issuer_name_1")).thenReturn("FIRST NAME");
    when(universeRow.getString("former_issuer_name_3")).thenReturn(" THIRD NAME ");
    when(universeRow.getString("industry_basic")).thenReturn("Housing Finance Company");
    when(universeRow.getString("tax_free")).thenReturn("No");
    when(universeRow.getString("issuer_cin")).thenReturn("U65922MH2008PLC000001");
    when(universeRow.getObject("trade_date", LocalDate.class)).thenReturn(ANCHOR);
    when(universeRow.getBigDecimal("face_value")).thenReturn(new BigDecimal("1000.00"));
    when(universeRow.getBigDecimal("traded_volume"))
        .thenReturn(new BigDecimal("12345678901234567890"));
    for (VolumePeriod period : VolumePeriod.values()) {
      when(universeRow.getBigDecimal(ScreenerSql.volumeColumn(period)))
          .thenReturn(BigDecimal.valueOf(period.windowStartExclusive(ANCHOR).toEpochDay()));
    }
  }

  private static ResultSet cashFlowRow() throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn(ISIN);
    when(row.getInt("interest_date_count")).thenReturn(2);
    Array fromAsOf = dateArray("2025-06-08", "2026-06-08");
    Array last = dateArray("2028-06-08", "2029-06-08");
    when(row.getArray("dates_from_as_of")).thenReturn(fromAsOf);
    when(row.getArray("last_dates")).thenReturn(last);
    when(row.getBoolean("has_partial_redemption")).thenReturn(true);
    return row;
  }

  private static ResultSet ratingRow() throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn(ISIN);
    when(row.getString("rating_agency_name")).thenReturn("CRISIL", (String) null);
    when(row.getString("rating")).thenReturn("AA+", "A");
    when(row.getObject("rating_date", LocalDate.class))
        .thenReturn(LocalDate.parse("2025-06-01"), (LocalDate) null);
    when(row.getString("outlook")).thenReturn("Stable", (String) null);
    when(row.getObject("first_recorded_at", OffsetDateTime.class)).thenReturn(RECORDED);
    return row;
  }

  private static Array dateArray(String... dates) throws SQLException {
    Array array = mock(Array.class);
    when(array.getArray())
        .thenReturn(Arrays.stream(dates).map(LocalDate::parse).map(Date::valueOf).toArray());
    return array;
  }
}
