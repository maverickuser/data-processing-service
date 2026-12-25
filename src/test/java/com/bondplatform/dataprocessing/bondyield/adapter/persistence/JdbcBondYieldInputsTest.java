package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.CouponTerms;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Checks how the adapter binds and maps. Whether the SQL does what it should is proven against
 * PostgreSQL, as the recompute role, in {@code BondYieldStorageIT}.
 */
class JdbcBondYieldInputsTest {

  private static final Isin FIRST = Isin.of("INE000000001");
  private static final Isin SECOND = Isin.of("INE000000002");

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final JdbcBondYieldInputs inputs = new JdbcBondYieldInputs(jdbc);

  @Test
  void readsNothingForNoBonds() {
    assertThat(inputs.inputsFor(List.of())).isEmpty();

    verifyNoInteractions(jdbc);
  }

  @Test
  void groupsCashFlowsAndDatesByBondAndGivesAnUnknownBondNoInputs() throws SQLException {
    feed(BondYieldSql.SCHEDULED_CASH_FLOWS, cashFlowRow("INE000000001", "2026-06-30"));
    feed(BondYieldSql.SECURITY_INPUTS, datesRow("INE000000001", "2020-01-01", "2030-01-01"));

    Map<Isin, YieldInputs> read = inputs.inputsFor(List.of(FIRST, SECOND, FIRST));

    assertThat(read.keySet()).containsExactly(FIRST, SECOND);
    YieldInputs first = Objects.requireNonNull(read.get(FIRST));
    assertThat(first.allotmentDate()).isEqualTo(LocalDate.of(2020, 1, 1));
    assertThat(first.redemptionDate()).isEqualTo(LocalDate.of(2030, 1, 1));
    assertThat(first.cashFlows())
        .singleElement()
        .satisfies(
            flow -> {
              assertThat(flow.eventType()).isEqualTo("Interest");
              assertThat(flow.dueDate()).isEqualTo(LocalDate.of(2026, 6, 30));
              assertThat(flow.recordDate()).isEqualTo(LocalDate.of(2026, 6, 15));
              assertThat(flow.amount()).isEqualTo(new BigDecimal("45.50"));
              assertThat(flow.newFaceValue()).isNull();
              assertThat(flow.firstRecordedAt()).hasToString("2026-12-01T00:00:00Z");
            });
    YieldInputs second = Objects.requireNonNull(read.get(SECOND));
    assertThat(second.cashFlows()).isEmpty();
    assertThat(second.allotmentDate()).isNull();
    assertThat(second.redemptionDate()).isNull();
    assertThat(first.couponRate()).as("no coupon_rate_value").isNull();
    assertThat(second.couponRate()).isNull();
  }

  @Test
  void readsTheStoredCouponPercentAsAnExactDecimal() throws SQLException {
    ResultSet dates = datesRow("INE000000002", "2021-01-01", "2031-01-01");
    when(dates.getBigDecimal("coupon_rate_value")).thenReturn(new BigDecimal("9.4500"));
    feed(BondYieldSql.SECURITY_INPUTS, dates);

    YieldInputs second = Objects.requireNonNull(inputs.inputsFor(List.of(SECOND)).get(SECOND));

    assertThat(second.couponRate()).isEqualTo(new BigDecimal("0.094500"));
    assertThat(second.cashFlows()).isEmpty();
    assertThat(second.allotmentDate()).isEqualTo(LocalDate.of(2021, 1, 1));
  }

  @Test
  void readsCompleteStoredTermsAndIncompleteOrAbsentOnesAsNone() throws SQLException {
    ResultSet complete = datesRow("INE000000001", "2021-01-01", "2031-01-01");
    when(complete.getString("coupon_basis")).thenReturn("Fixed Interest");
    when(complete.getString("coupon_rate_text")).thenReturn("9.45%");
    when(complete.getString("interest_frequency_text")).thenReturn("Half yearly");
    when(complete.getString("day_count_convention")).thenReturn("Actual/actual");
    when(complete.getString("redemption_type")).thenReturn("Full");
    when(complete.getBigDecimal("coupon_rate_value")).thenReturn(new BigDecimal("9.45"));
    when(complete.getBigDecimal("original_face_value")).thenReturn(new BigDecimal("1000"));
    ResultSet incomplete = datesRow("INE000000002", "2021-01-01", "2031-01-01");
    when(incomplete.getString("coupon_basis")).thenReturn("Fixed Interest");
    feed(BondYieldSql.SECURITY_INPUTS, complete, incomplete);
    Isin unknown = Isin.of("INE000000003");

    Map<Isin, YieldInputs> read = inputs.inputsFor(List.of(FIRST, SECOND, unknown));

    assertThat(Objects.requireNonNull(read.get(FIRST)).couponTerms())
        .isEqualTo(
            new CouponTerms(
                2,
                List.of(new BigDecimal("9.45")),
                true,
                true,
                false,
                false,
                true,
                new BigDecimal("1000")));
    assertThat(Objects.requireNonNull(read.get(SECOND)).couponTerms()).isNull();
    assertThat(Objects.requireNonNull(read.get(unknown)).couponTerms()).isNull();
  }

  @Test
  void readsNoEvidenceForNoBonds() {
    assertThat(inputs.evidenceFor(List.of())).isEmpty();

    verifyNoInteractions(jdbc);
  }

  @Test
  void groupsEvidenceDaysByBondInOneStatementAndGivesBondsWithoutSummaryNoDays()
      throws SQLException {
    ResultSet reported = evidenceRow("2026-12-17");
    when(reported.getBigDecimal("weighted_average_price")).thenReturn(new BigDecimal("99.8000"));
    ResultSet bare = mock(ResultSet.class);
    when(bare.getString("isin")).thenReturn("INE000000001");
    when(bare.getObject("trade_date", LocalDate.class)).thenReturn(LocalDate.of(2026, 12, 18));
    ResultSet unlisted = evidenceRow("2026-12-18");
    when(unlisted.getString("isin")).thenReturn("INE000000003");
    feed(BondYieldSql.EVIDENCE_WINDOWS, reported, bare, unlisted);

    Map<Isin, List<BasisEvidenceDay>> read = inputs.evidenceFor(List.of(FIRST, SECOND, FIRST));

    assertThat(read.keySet()).containsExactly(FIRST, SECOND);
    assertThat(read.get(FIRST))
        .containsExactly(
            new BasisEvidenceDay(
                LocalDate.of(2026, 12, 17),
                new BigDecimal("1012.50"),
                new BigDecimal("1000.00"),
                BigInteger.valueOf(40),
                BigInteger.valueOf(3),
                new BigDecimal("99.8000")),
            new BasisEvidenceDay(LocalDate.of(2026, 12, 18), null, null, null, null, null));
    assertThat(read.get(SECOND)).isEmpty();
    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(eq(BondYieldSql.EVIDENCE_WINDOWS), bound.capture(), any(RowCallbackHandler.class));
    assertThat((String[]) bound.getValue().getValue("isins"))
        .containsExactly("INE000000001", "INE000000002");
  }

  private static ResultSet evidenceRow(String tradeDate) throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn("INE000000001");
    when(row.getObject("trade_date", LocalDate.class)).thenReturn(LocalDate.parse(tradeDate));
    when(row.getBigDecimal("close_price")).thenReturn(new BigDecimal("1012.50"));
    when(row.getBigDecimal("face_value")).thenReturn(new BigDecimal("1000.00"));
    when(row.getBigDecimal("traded_volume")).thenReturn(new BigDecimal("40"));
    when(row.getBigDecimal("number_of_trades")).thenReturn(new BigDecimal("3"));
    return row;
  }

  @Test
  void bindsEachListedIsinOnceAsOneArray() throws SQLException {
    inputs.inputsFor(List.of(SECOND, FIRST, SECOND));

    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(eq(BondYieldSql.SECURITY_INPUTS), bound.capture(), any(RowCallbackHandler.class));
    assertThat((String[]) bound.getValue().getValue("isins"))
        .containsExactly("INE000000002", "INE000000001");
  }

  @Test
  void cashFlowWithoutRecordingTimeFailsNamingOnlyTheColumn() throws SQLException {
    ResultSet row = cashFlowRow("INE000000001", "2026-06-30");
    when(row.getObject("first_recorded_at", OffsetDateTime.class)).thenReturn(null);
    feed(BondYieldSql.SCHEDULED_CASH_FLOWS, row);

    assertThatThrownBy(() -> inputs.inputsFor(List.of(FIRST)))
        .isInstanceOf(DataRetrievalFailureException.class)
        .hasMessage("Column first_recorded_at has no value");
  }

  @Test
  void mapsSummaryExactlyAndWholeVolumeToInteger() throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn("INE000000001");
    when(row.getObject("trade_date", LocalDate.class)).thenReturn(LocalDate.of(2026, 12, 18));
    when(row.getString("exchange_name")).thenReturn("BSE");
    when(row.getBigDecimal("close_price")).thenReturn(new BigDecimal("98.50"));
    when(row.getBigDecimal("face_value")).thenReturn(new BigDecimal("100.00"));
    when(row.getBigDecimal("traded_volume")).thenReturn(new BigDecimal("1200"));
    when(row.getBigDecimal("turnover")).thenReturn(new BigDecimal("118200.00"));
    ResultSet noVolume = mock(ResultSet.class);
    when(noVolume.getString("isin")).thenReturn("INE000000001");
    when(noVolume.getObject("trade_date", LocalDate.class)).thenReturn(LocalDate.of(2026, 12, 19));
    when(noVolume.getString("exchange_name")).thenReturn("BSE");
    mapRows(BondYieldSql.BSE_SUMMARIES, row, noVolume);

    List<YieldPrices> read = inputs.bseSummaries(FIRST, LocalDate.of(2026, 12, 1));

    assertThat(read)
        .containsExactly(
            new YieldPrices(
                FIRST,
                LocalDate.of(2026, 12, 18),
                "BSE",
                new BigDecimal("98.50"),
                new BigDecimal("100.00"),
                BigInteger.valueOf(1200),
                new BigDecimal("118200.00")),
            new YieldPrices(FIRST, LocalDate.of(2026, 12, 19), "BSE", null, null, null, null));
    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc).query(eq(BondYieldSql.BSE_SUMMARIES), bound.capture(), any(RowMapper.class));
    assertThat(bound.getValue().getValue("isin")).isEqualTo("INE000000001");
    assertThat(bound.getValue().getValue("fromExclusive")).isEqualTo(LocalDate.of(2026, 12, 1));
  }

  @Test
  void bindsNoLowerBoundAsNull() {
    inputs.bseSummaries(FIRST, null);

    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc).query(eq(BondYieldSql.BSE_SUMMARIES), bound.capture(), any(RowMapper.class));
    assertThat(bound.getValue().hasValue("fromExclusive")).isTrue();
    assertThat(bound.getValue().getValue("fromExclusive")).isNull();
  }

  @Test
  void listsIsinsAfterOneWithLimit() throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn("INE000000002");
    mapRows(BondYieldSql.ISINS_WITH_BSE_SUMMARIES, row);

    assertThat(inputs.isinsWithBseSummaries(FIRST, 500)).containsExactly(SECOND);

    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(eq(BondYieldSql.ISINS_WITH_BSE_SUMMARIES), bound.capture(), any(RowMapper.class));
    assertThat(bound.getValue().getValue("afterIsin")).isEqualTo("INE000000001");
    assertThat(bound.getValue().getValue("limit")).isEqualTo(500);
  }

  @Test
  void listsFromTheStartWithNoIsin() {
    inputs.isinsWithBseSummaries(null, 1);

    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(eq(BondYieldSql.ISINS_WITH_BSE_SUMMARIES), bound.capture(), any(RowMapper.class));
    assertThat(bound.getValue().getValue("afterIsin")).isNull();
  }

  @Test
  void refusesLimitBelowOne() {
    assertThatThrownBy(() -> inputs.isinsWithBseSummaries(null, 0))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(jdbc);
  }

  @Test
  void anchorIsTheLatestDateOrEmpty() throws SQLException {
    ResultSet dated = mock(ResultSet.class);
    when(dated.getObject("anchor_date", LocalDate.class)).thenReturn(LocalDate.of(2026, 12, 19));
    ResultSet none = mock(ResultSet.class);
    mapRows(BondYieldSql.ANCHOR_DATE, dated);
    assertThat(inputs.anchorDate()).contains(LocalDate.of(2026, 12, 19));

    mapRows(BondYieldSql.ANCHOR_DATE, none);
    assertThat(inputs.anchorDate()).isEqualTo(Optional.empty());
  }

  private static ResultSet cashFlowRow(String isin, String dueDate) throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn(isin);
    when(row.getString("event_type")).thenReturn("Interest");
    when(row.getObject("due_date", LocalDate.class)).thenReturn(LocalDate.parse(dueDate));
    when(row.getObject("record_date", LocalDate.class)).thenReturn(LocalDate.of(2026, 6, 15));
    when(row.getBigDecimal("amount_payable")).thenReturn(new BigDecimal("45.50"));
    when(row.getObject("first_recorded_at", OffsetDateTime.class))
        .thenReturn(OffsetDateTime.parse("2026-12-01T00:00:00Z"));
    return row;
  }

  private static ResultSet datesRow(String isin, String allotment, String redemption)
      throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn(isin);
    when(row.getObject("allotment_date", LocalDate.class)).thenReturn(LocalDate.parse(allotment));
    when(row.getObject("redemption_date", LocalDate.class)).thenReturn(LocalDate.parse(redemption));
    return row;
  }

  /** Makes the statement's callback receive each row. */
  private void feed(String sql, ResultSet... rows) {
    doAnswer(
            call -> {
              RowCallbackHandler handler = call.getArgument(2);
              for (ResultSet row : rows) {
                handler.processRow(row);
              }
              return null;
            })
        .when(jdbc)
        .query(eq(sql), any(SqlParameterSource.class), any(RowCallbackHandler.class));
  }

  /** Makes the statement's row mapper receive each row and return the mapped list. */
  private void mapRows(String sql, ResultSet... rows) {
    when(jdbc.query(eq(sql), any(SqlParameterSource.class), any(RowMapper.class)))
        .thenAnswer(
            call -> {
              RowMapper<?> mapper = call.getArgument(2);
              java.util.ArrayList<Object> mapped = new java.util.ArrayList<>();
              int index = 0;
              for (ResultSet row : rows) {
                mapped.add(mapper.mapRow(row, index++));
              }
              return mapped;
            });
  }

  @Test
  void termsParserDefectStaysWithItsBond() {
    CouponTerms.Stored stored =
        new CouponTerms.Stored(
            null, null, null, null, null, null, null, null, null, null, null, null, null);

    assertThat(
            JdbcBondYieldInputs.termsOf(
                "INE000000001",
                stored,
                terms -> {
                  throw new IllegalStateException("defect");
                }))
        .isNull();
  }
}
