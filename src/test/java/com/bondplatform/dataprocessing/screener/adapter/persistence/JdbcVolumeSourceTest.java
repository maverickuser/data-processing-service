package com.bondplatform.dataprocessing.screener.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.screener.domain.DailyTrade;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.VolumeRead;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.Metric;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Review R7 of decision 0015: a transaction that cannot begin fails as a resource failure. Decision
 * 0045: the third statement's parameters and how its rows become trades; {@code JdbcVolumeSourceIT}
 * proves the statement itself.
 */
class JdbcVolumeSourceTest {

  private static final Isin BOND = Isin.of("INE831R08076");
  private static final LocalDate FROM_EXCLUSIVE = LocalDate.parse("2026-06-01");
  private static final LocalDate DAY = LocalDate.parse("2026-06-02");
  private static final LocalDate TO = LocalDate.parse("2026-06-30");

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
  private final RecordedMetrics metrics = new RecordedMetrics();
  private final JdbcVolumeSource source = new JdbcVolumeSource(jdbc, transactions, metrics);

  @Test
  void transactionThatCannotBeginFailsAsResourceFailure() {
    CannotCreateTransactionException unreachable =
        new CannotCreateTransactionException("Could not open JDBC Connection");
    when(transactions.getTransaction(any())).thenThrow(unreachable);

    assertThatThrownBy(() -> source.read(Set.of(BOND), FROM_EXCLUSIVE, TO, null))
        .isInstanceOf(DataAccessResourceFailureException.class)
        .hasMessage("The volume series transaction failed")
        .hasCause(unreachable);
    verifyNoInteractions(jdbc);
  }

  @Test
  void withoutDetailedBondNoTradesAreRead() {
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

    assertThat(source.read(Set.of(BOND), FROM_EXCLUSIVE, TO, null).trades()).isEmpty();

    verify(jdbc, never()).query(anyString(), anyMap(), any(RowMapper.class));
  }

  @Test
  void recordedValuesAreReadAsStoredWithinTheWindow() throws SQLException {
    ResultSet row = row("0.081234567890", null, null);
    when(row.getBigDecimal("close_price")).thenReturn(new BigDecimal("101.2500"));
    when(row.getBigDecimal("number_of_trades")).thenReturn(new BigDecimal("12.0"));
    when(row.getBigDecimal("turnover")).thenReturn(new BigDecimal("2530000.50"));
    when(row.getInt("calculation_version")).thenReturn(2);
    when(row.getString("price_basis")).thenReturn("CLEAN");
    when(row.getString("price_basis_source")).thenReturn("SOURCE");

    assertThat(readTrades(row))
        .containsExactly(
            Map.entry(
                DAY,
                new DailyTrade(
                    new BigDecimal("101.2500"),
                    BigInteger.valueOf(12),
                    new BigDecimal("2530000.50"),
                    YieldFigure.shown(new BigDecimal("0.081234567890")),
                    PriceBasis.CLEAN,
                    PriceBasisSource.SOURCE)));
    verify(jdbc)
        .query(
            eq(JdbcVolumeSource.DAILY_TRADES),
            eq(Map.of("detailed", BOND.value(), "fromExclusive", FROM_EXCLUSIVE, "to", TO)),
            any(RowMapper.class));
    assertThat(metrics.all()).isEmpty();
  }

  @Test
  void missingValuesStayNullAndMissingRecordIsNotYetComputed() throws SQLException {
    assertThat(readTrades(row(null, null, null)).get(DAY))
        .isEqualTo(
            new DailyTrade(
                null, null, null, YieldFigure.absent(YieldReason.NOT_YET_COMPUTED), null, null));
  }

  @Test
  void versionOneRecordHasNoPriceBasisWhateverItsColumnsHold() throws SQLException {
    ResultSet row = row("0.08", null, null);
    when(row.getInt("calculation_version")).thenReturn(1);
    when(row.getString("price_basis")).thenReturn("DIRTY");
    when(row.getString("price_basis_source")).thenReturn("INFERRED");

    DailyTrade trade = Objects.requireNonNull(readTrades(row).get(DAY));

    assertThat(trade.priceBasis()).isNull();
    assertThat(trade.priceBasisSource()).isNull();
    assertThat(trade.xirr()).isEqualTo(YieldFigure.shown(new BigDecimal("0.08")));
  }

  @Test
  void hiddenYieldKeepsItsStoredReason() throws SQLException {
    DailyTrade trade =
        Objects.requireNonNull(readTrades(row("0.6", "OUT_OF_RANGE", null)).get(DAY));

    assertThat(trade.xirr()).isEqualTo(YieldFigure.outOfRange(new BigDecimal("0.6")));
  }

  @Test
  void unreadableRepairHidesTheYieldAsCalculationErrorAndIsCounted() throws SQLException {
    DailyTrade trade =
        Objects.requireNonNull(
            readTrades(row("0.08", null, "{\"frequency\":\"secret\"}")).get(DAY));

    assertThat(trade.xirr()).isEqualTo(YieldFigure.absent(YieldReason.CALCULATION_ERROR));
    assertThat(metrics.of(Metric.UNREADABLE_SCHEDULE_REPAIRS)).hasSize(1);
  }

  @Test
  void unknownStoredReasonFailsNamingItsRowButNeverTheValue() throws SQLException {
    ResultSet row = row(null, "SECRET_REASON_TEXT", null);

    assertThatThrownBy(() -> readTrades(row))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage(
            "A stored yield column has an unknown value, isin=INE831R08076, tradeDate=2026-06-02")
        .hasNoCause();
  }

  private static ResultSet row(
      @Nullable String xirr, @Nullable String reason, @Nullable String repair) throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getObject("trade_date", LocalDate.class)).thenReturn(DAY);
    when(row.getBigDecimal("xirr")).thenReturn(xirr == null ? null : new BigDecimal(xirr));
    when(row.getString("xirr_reason")).thenReturn(reason);
    when(row.getString("schedule_repair")).thenReturn(repair);
    return row;
  }

  /** Reads the bond with the third statement answering one row; the other statements find none. */
  private Map<LocalDate, DailyTrade> readTrades(ResultSet row) {
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(jdbc.query(eq(JdbcVolumeSource.DAILY_TRADES), anyMap(), any(RowMapper.class)))
        .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(2).mapRow(row, 0)));
    VolumeRead read = source.read(Set.of(BOND), FROM_EXCLUSIVE, TO, BOND);
    assertThat(read.volumes().marketDays()).isEmpty();
    return read.trades();
  }
}
