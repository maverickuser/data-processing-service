package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import com.bondplatform.dataprocessing.bondyield.application.BondYieldStore;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores yield records in {@code securities_data.security_yields} and takes the security row lock,
 * inside the caller's transaction. The database re-checks every invariant of {@code
 * BondYieldRecord}, so a record it refuses is a defect, never a data condition.
 */
@Repository
public class JdbcBondYieldStore implements BondYieldStore {

  /** Rows per database round trip; the caller's transaction spans all of them. */
  static final int BATCH_SIZE = 500;

  /** Key order, so two transactions touching the same rows lock them in the same order. */
  private static final Comparator<BondYieldRecord> KEY_ORDER =
      Comparator.comparing((BondYieldRecord record) -> record.isin().value())
          .thenComparing(BondYieldRecord::tradeDate)
          .thenComparing(BondYieldRecord::exchangeName);

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final NamedParameterJdbcOperations jdbc;

  /** Creates the adapter. */
  public JdbcBondYieldStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void upsert(Collection<BondYieldRecord> records, Instant computedAt) {
    OffsetDateTime timestamp = computedAt.atOffset(ZoneOffset.UTC);
    List<BondYieldRecord> ordered = records.stream().sorted(KEY_ORDER).toList();
    for (int start = 0; start < ordered.size(); start += BATCH_SIZE) {
      List<BondYieldRecord> batch =
          ordered.subList(start, Math.min(start + BATCH_SIZE, ordered.size()));
      jdbc.batchUpdate(
          BondYieldSql.UPSERT,
          batch.stream()
              .map(record -> parametersOf(record, timestamp))
              .toArray(SqlParameterSource[]::new));
    }
  }

  @Override
  public boolean lockSecurity(Isin isin) {
    return !jdbc.queryForList(
            BondYieldSql.LOCK_SECURITY, Map.of("isin", isin.value()), String.class)
        .isEmpty();
  }

  @Override
  public void limitLockWait(Duration timeout) {
    jdbc.queryForObject(
        BondYieldSql.LIMIT_LOCK_WAIT, Map.of("timeout", timeout.toMillis() + "ms"), String.class);
  }

  private static SqlParameterSource parametersOf(
      BondYieldRecord record, OffsetDateTime computedAt) {
    return new MapSqlParameterSource()
        .addValue("isin", record.isin().value())
        .addValue("tradeDate", record.tradeDate())
        .addValue("exchangeName", record.exchangeName())
        .addValue("calculationVersion", record.calculationVersion())
        .addValue("settlementDate", record.settlementDate())
        .addValue("cleanPrice", record.cleanPrice())
        .addValue("accruedInterest", record.accruedInterest())
        .addValue("dirtyPrice", record.dirtyPrice())
        .addValue("vwapPrice", record.vwapPrice())
        .addValue("streetYieldCompounding", nameOf(record.streetYieldCompounding()))
        .addValue("xirr", record.xirr().value())
        .addValue("xirrReason", nameOf(record.xirr()))
        .addValue("streetYield", record.streetYield().value())
        .addValue("streetYieldReason", nameOf(record.streetYield()))
        .addValue("vwapYield", record.vwapYield().value())
        .addValue("vwapYieldReason", nameOf(record.vwapYield()))
        .addValue("priceBasis", nameOf(record.priceBasis()))
        .addValue("priceBasisSource", nameOf(record.priceBasisSource()))
        .addValue("computedAt", computedAt)
        // Always written, NULL when empty, so a recompute leaves no stale repair
        .addValue("scheduleRepair", jsonOf(record.scheduleRepair()));
  }

  private static @Nullable String jsonOf(@Nullable ScheduleRepair repair) {
    return repair == null ? null : JSON.writeValueAsString(repair.toStored());
  }

  private static @Nullable String nameOf(@Nullable Enum<?> value) {
    return value == null ? null : value.name();
  }

  private static @Nullable String nameOf(YieldFigure figure) {
    return nameOf(figure.reason());
  }
}
