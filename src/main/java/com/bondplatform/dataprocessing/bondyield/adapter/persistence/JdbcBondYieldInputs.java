package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import com.bondplatform.dataprocessing.bondyield.application.BondYieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.CouponTerms;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.EmptySqlParameterSource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Repository;

/**
 * Reads the yield inputs with the statements of {@link BondYieldSql}, inside the caller's
 * transaction. {@code NUMERIC} values keep their stored scale; a cash flow without its recording
 * time fails as a {@link DataRetrievalFailureException} naming the column only.
 */
@Repository
public class JdbcBondYieldInputs implements BondYieldInputs {

  private static final Logger LOG = LoggerFactory.getLogger(JdbcBondYieldInputs.class);

  private final NamedParameterJdbcOperations jdbc;

  /** Creates the adapter; nothing is read until a method is called. */
  public JdbcBondYieldInputs(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Map<Isin, YieldInputs> inputsFor(Collection<Isin> isins) {
    if (isins.isEmpty()) {
      return Map.of();
    }
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("isins", isins.stream().map(Isin::value).distinct().toArray(String[]::new));
    Map<String, List<StoredCashFlow>> flows = new HashMap<>();
    jdbc.query(
        BondYieldSql.SCHEDULED_CASH_FLOWS,
        parameters,
        row -> {
          flows
              .computeIfAbsent(row.getString("isin"), isin -> new ArrayList<>())
              .add(cashFlowOf(row));
        });
    Map<String, YieldInputs> securities = new HashMap<>();
    jdbc.query(
        BondYieldSql.SECURITY_INPUTS,
        parameters,
        row -> {
          String isin = row.getString("isin");
          BigDecimal percent = row.getBigDecimal("coupon_rate_value");
          BigDecimal rate = percent == null ? null : percent.movePointLeft(2);
          securities.put(
              isin,
              new YieldInputs(
                  flows.getOrDefault(isin, List.of()),
                  row.getObject("allotment_date", LocalDate.class),
                  row.getObject("redemption_date", LocalDate.class),
                  rate,
                  termsOf(isin, storedTermsOf(row), stored -> CouponTerms.parse(stored, rate))));
        });
    Map<Isin, YieldInputs> inputs = new LinkedHashMap<>();
    for (Isin isin : isins) {
      inputs.put(
          isin,
          securities.getOrDefault(
              isin.value(),
              new YieldInputs(flows.getOrDefault(isin.value(), List.of()), null, null)));
    }
    return inputs;
  }

  /**
   * The bond's parsed terms, or {@code null} when incomplete; a defect of the parser is contained
   * to the bond, which then reads as incomplete. The term texts are never logged.
   */
  static @Nullable CouponTerms termsOf(
      String isin,
      CouponTerms.Stored stored,
      Function<CouponTerms.Stored, Optional<CouponTerms>> parser) {
    try {
      return parser.apply(stored).orElse(null);
    } catch (RuntimeException failure) {
      LOG.warn(
          "Coupon terms unreadable, isin={}, exceptionClass={}",
          isin,
          failure.getClass().getName());
      return null;
    }
  }

  private static CouponTerms.Stored storedTermsOf(ResultSet row) throws SQLException {
    return new CouponTerms.Stored(
        row.getString("coupon_basis"),
        row.getString("coupon_rate_text"),
        row.getString("coupon_reset_text"),
        row.getString("interest_frequency_text"),
        row.getString("day_count_convention"),
        row.getString("step_up_available"),
        row.getString("step_down_available"),
        row.getString("redemption_premium"),
        row.getString("perpetual_in_nature"),
        row.getString("instrument_description"),
        row.getString("coupon_type"),
        row.getString("redemption_type"),
        row.getBigDecimal("original_face_value"));
  }

  @Override
  public Map<Isin, List<BasisEvidenceDay>> evidenceFor(Collection<Isin> isins) {
    Map<Isin, List<BasisEvidenceDay>> evidence = new LinkedHashMap<>();
    isins.forEach(isin -> evidence.put(isin, new ArrayList<>()));
    if (isins.isEmpty()) {
      return evidence;
    }
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("isins", isins.stream().map(Isin::value).distinct().toArray(String[]::new));
    jdbc.query(
        BondYieldSql.EVIDENCE_WINDOWS,
        parameters,
        row -> {
          List<BasisEvidenceDay> days =
              evidence.get(Isin.of(Objects.requireNonNull(row.getString("isin"))));
          if (days != null) {
            days.add(
                new BasisEvidenceDay(
                    Objects.requireNonNull(row.getObject("trade_date", LocalDate.class)),
                    row.getBigDecimal("close_price"),
                    row.getBigDecimal("face_value"),
                    wholeOf(row.getBigDecimal("traded_volume")),
                    wholeOf(row.getBigDecimal("number_of_trades")),
                    row.getBigDecimal("weighted_average_price")));
          }
        });
    return evidence;
  }

  private static @Nullable BigInteger wholeOf(@Nullable BigDecimal value) {
    return value == null ? null : value.toBigIntegerExact();
  }

  @Override
  public List<YieldPrices> bseSummaries(Isin isin, @Nullable LocalDate fromExclusive) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("isin", isin.value())
            .addValue("fromExclusive", fromExclusive);
    return jdbc.query(
        BondYieldSql.BSE_SUMMARIES,
        parameters,
        (row, rowNumber) -> {
          BigDecimal volume = row.getBigDecimal("traded_volume");
          return new YieldPrices(
              Isin.of(Objects.requireNonNull(row.getString("isin"))),
              Objects.requireNonNull(row.getObject("trade_date", LocalDate.class)),
              Objects.requireNonNull(row.getString("exchange_name")),
              row.getBigDecimal("close_price"),
              row.getBigDecimal("face_value"),
              volume == null ? null : volume.toBigIntegerExact(),
              row.getBigDecimal("turnover"));
        });
  }

  @Override
  public List<Isin> isinsWithBseSummaries(@Nullable Isin afterIsin, int limit) {
    if (limit < 1) {
      throw new IllegalArgumentException("limit must be 1 or more");
    }
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("afterIsin", afterIsin == null ? null : afterIsin.value())
            .addValue("limit", limit);
    return jdbc.query(
        BondYieldSql.ISINS_WITH_BSE_SUMMARIES,
        parameters,
        (row, rowNumber) -> Isin.of(Objects.requireNonNull(row.getString("isin"))));
  }

  @Override
  public Optional<LocalDate> anchorDate() {
    return jdbc.query(
            BondYieldSql.ANCHOR_DATE,
            EmptySqlParameterSource.INSTANCE,
            (row, rowNumber) -> Optional.ofNullable(anchorOf(row)))
        .getFirst();
  }

  private static @Nullable LocalDate anchorOf(ResultSet row) throws SQLException {
    return row.getObject("anchor_date", LocalDate.class);
  }

  private static StoredCashFlow cashFlowOf(ResultSet row) throws SQLException {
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
  }
}
