package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.StreetCompounding;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Checks what the store sends to JDBC. Whether the SQL does what it should is proven against
 * PostgreSQL, as the recompute role, in {@code BondYieldStorageIT}.
 */
class JdbcBondYieldStoreTest {

  private static final Instant COMPUTED_AT = Instant.parse("2026-12-21T10:00:00Z");

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final JdbcBondYieldStore store = new JdbcBondYieldStore(jdbc);

  // U-SCR-63 (decision 0038): the column is always bound, NULL without a repair
  @Test
  void bindsTheScheduleRepairAsJsonAndNullWithoutOne() {
    BondYieldRecord plain =
        new BondYieldRecord(
            Isin.of("INE000000001"),
            LocalDate.of(2026, 12, 18),
            "BSE",
            2,
            LocalDate.of(2026, 12, 21),
            null,
            null,
            null,
            null,
            null,
            YieldFigure.absent(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS),
            YieldFigure.absent(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS),
            YieldFigure.absent(YieldReason.SCHEDULE_DIFFERS_FROM_TERMS),
            PriceBasis.CLEAN,
            PriceBasisSource.DEFAULT,
            false,
            false,
            false,
            null,
            new ScheduleRepair(
                1,
                List.of(),
                new ScheduleRepair.Mismatch(
                    ScheduleRepair.MismatchCode.LONG_PERIOD,
                    LocalDate.of(2027, 1, 5),
                    new BigDecimal("73.80"),
                    null)),
            false);

    store.upsert(List.of(plain), COMPUTED_AT);

    assertThat(singleBatch()[0].getValue("scheduleRepair"))
        .isEqualTo(
            "{\"frequency\":1,\"mismatch\":{\"code\":\"LONG_PERIOD\",\"dueDate\":\"2027-01-05\","
                + "\"published\":\"73.80\",\"expected\":null}}");
  }

  @Test
  void bindsEveryColumnOfRecordWithReasonsAsNames() {
    BondYieldRecord record =
        new BondYieldRecord(
            Isin.of("INE000000001"),
            LocalDate.of(2026, 12, 18),
            "BSE",
            2,
            LocalDate.of(2026, 12, 21),
            new BigDecimal("98.50"),
            new BigDecimal("1.25"),
            new BigDecimal("99.75"),
            new BigDecimal("98.40"),
            StreetCompounding.HALF_YEARLY,
            YieldFigure.shown(new BigDecimal("0.091234567890")),
            YieldFigure.outOfRange(new BigDecimal("0.600000000000")),
            YieldFigure.absent(YieldReason.NOT_CONVERGED),
            PriceBasis.DIRTY,
            PriceBasisSource.SOURCE);

    store.upsert(List.of(record), COMPUTED_AT);

    SqlParameterSource bound = singleBatch()[0];
    assertThat(bound.getValue("scheduleRepair")).isNull();
    assertThat(bound.getValue("isin")).isEqualTo("INE000000001");
    assertThat(bound.getValue("tradeDate")).isEqualTo(LocalDate.of(2026, 12, 18));
    assertThat(bound.getValue("exchangeName")).isEqualTo("BSE");
    assertThat(bound.getValue("calculationVersion")).isEqualTo(2);
    assertThat(bound.getValue("settlementDate")).isEqualTo(LocalDate.of(2026, 12, 21));
    assertThat(bound.getValue("cleanPrice")).isEqualTo(new BigDecimal("98.50"));
    assertThat(bound.getValue("accruedInterest")).isEqualTo(new BigDecimal("1.25"));
    assertThat(bound.getValue("dirtyPrice")).isEqualTo(new BigDecimal("99.75"));
    assertThat(bound.getValue("vwapPrice")).isEqualTo(new BigDecimal("98.40"));
    assertThat(bound.getValue("streetYieldCompounding")).isEqualTo("HALF_YEARLY");
    assertThat(bound.getValue("xirr")).isEqualTo(new BigDecimal("0.091234567890"));
    assertThat(bound.getValue("xirrReason")).isNull();
    assertThat(bound.getValue("streetYield")).isEqualTo(new BigDecimal("0.600000000000"));
    assertThat(bound.getValue("streetYieldReason")).isEqualTo("OUT_OF_RANGE");
    assertThat(bound.getValue("vwapYield")).isNull();
    assertThat(bound.getValue("vwapYieldReason")).isEqualTo("NOT_CONVERGED");
    assertThat(bound.getValue("priceBasis")).isEqualTo("DIRTY");
    assertThat(bound.getValue("priceBasisSource")).isEqualTo("SOURCE");
    assertThat(bound.getValue("computedAt")).isEqualTo(COMPUTED_AT.atOffset(ZoneOffset.UTC));
  }

  @Test
  void bindsAbsentValuesAsNullSoTheyOverwrite() {
    store.upsert(List.of(failed("INE000000001")), COMPUTED_AT);

    SqlParameterSource bound = singleBatch()[0];
    for (String optional :
        List.of(
            "cleanPrice",
            "accruedInterest",
            "dirtyPrice",
            "vwapPrice",
            "streetYieldCompounding",
            "xirr",
            "streetYield",
            "vwapYield")) {
      assertThat(bound.hasValue(optional)).as(optional).isTrue();
      assertThat(bound.getValue(optional)).as(optional).isNull();
    }
    assertThat(bound.getValue("xirrReason")).isEqualTo("CALCULATION_ERROR");
  }

  @Test
  void writesInBatchesOfFiveHundredInKeyOrder() {
    List<BondYieldRecord> records = new ArrayList<>();
    for (int index = 1_200; index >= 0; index--) {
      records.add(failed("TEST%08d".formatted(index)));
    }

    store.upsert(records, COMPUTED_AT);

    ArgumentCaptor<SqlParameterSource[]> batches =
        ArgumentCaptor.forClass(SqlParameterSource[].class);
    verify(jdbc, times(3)).batchUpdate(eq(BondYieldSql.UPSERT), batches.capture());
    assertThat(batches.getAllValues())
        .extracting(batch -> batch.length)
        .containsExactly(500, 500, 201);
    assertThat(batches.getAllValues().get(0)[0].getValue("isin")).isEqualTo("TEST00000000");
    assertThat(batches.getAllValues().get(2)[200].getValue("isin")).isEqualTo("TEST00001200");
  }

  @Test
  void ordersOneBondsRowsByTradeDate() {
    store.upsert(List.of(failed("INE000000001", 19), failed("INE000000001", 18)), COMPUTED_AT);

    assertThat(singleBatch())
        .extracting(bound -> bound.getValue("tradeDate"))
        .containsExactly(LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 19));
  }

  @Test
  void limitsTheLockWaitOfTheCurrentTransactionOnly() {
    store.limitLockWait(java.time.Duration.ofSeconds(30));

    assertThat(BondYieldSql.LIMIT_LOCK_WAIT)
        .contains("set_config('lock_timeout'")
        .endsWith("true)");
    verify(jdbc)
        .queryForObject(
            eq(BondYieldSql.LIMIT_LOCK_WAIT), eq(Map.of("timeout", "30000ms")), eq(String.class));
  }

  @Test
  void doesNotTouchTheDatabaseWhenThereIsNothingToWrite() {
    store.upsert(List.of(), COMPUTED_AT);

    verifyNoInteractions(jdbc);
  }

  @Test
  void upsertReplacesEveryValueOfKey() {
    assertThat(BondYieldSql.UPSERT)
        .contains("ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE SET")
        .contains("computed_at = EXCLUDED.computed_at")
        .contains("xirr_reason = EXCLUDED.xirr_reason");
  }

  @Test
  void locksTheSecurityRowAndReportsWhetherItExists() {
    when(jdbc.queryForList(eq(BondYieldSql.LOCK_SECURITY), any(Map.class), eq(String.class)))
        .thenReturn(List.of("INE000000001"))
        .thenReturn(List.of());

    assertThat(store.lockSecurity(Isin.of("INE000000001"))).isTrue();
    assertThat(store.lockSecurity(Isin.of("INE000000002"))).isFalse();
    assertThat(BondYieldSql.LOCK_SECURITY).endsWith("FOR UPDATE");
  }

  private SqlParameterSource[] singleBatch() {
    ArgumentCaptor<SqlParameterSource[]> batch =
        ArgumentCaptor.forClass(SqlParameterSource[].class);
    verify(jdbc).batchUpdate(eq(BondYieldSql.UPSERT), batch.capture());
    return batch.getValue();
  }

  private static BondYieldRecord failed(String isin) {
    return failed(isin, 18);
  }

  private static BondYieldRecord failed(String isin, int day) {
    YieldFigure error = YieldFigure.absent(YieldReason.CALCULATION_ERROR);
    return new BondYieldRecord(
        Isin.of(isin),
        LocalDate.of(2026, 12, day),
        "BSE",
        1,
        LocalDate.of(2026, 12, 21),
        null,
        null,
        null,
        null,
        null,
        error,
        error,
        error,
        null,
        null);
  }
}
