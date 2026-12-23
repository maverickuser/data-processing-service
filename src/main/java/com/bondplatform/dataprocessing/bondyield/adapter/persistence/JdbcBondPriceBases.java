package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

import com.bondplatform.dataprocessing.bondyield.application.BondPriceBases;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Stores price basis decisions in {@code securities_data.security_price_bases} and relabels {@code
 * security_yields} (LLD sections 26.5 and 26.6), inside the caller's transaction, with bound
 * parameters only. Not yet a bean: task D-2b2 wires it with the review.
 */
public class JdbcBondPriceBases implements BondPriceBases {

  private final NamedParameterJdbcOperations jdbc;

  /** Creates the adapter; nothing is read until a method is called. */
  public JdbcBondPriceBases(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Map<Isin, PriceBasisDecision> decisionsFor(Collection<Isin> isins) {
    if (isins.isEmpty()) {
      return Map.of();
    }
    Map<Isin, PriceBasisDecision> decisions = new LinkedHashMap<>();
    jdbc.query(
        BondYieldSql.PRICE_BASES,
        new MapSqlParameterSource()
            .addValue("isins", isins.stream().map(Isin::value).distinct().toArray(String[]::new)),
        row -> {
          decisions.put(
              Isin.of(row.getString("isin")),
              new PriceBasisDecision(
                  PriceBasis.valueOf(row.getString("price_basis")),
                  PriceBasisSource.valueOf(row.getString("price_basis_source")),
                  row.getObject("evidence_through", LocalDate.class),
                  row.getInt("source_clean_days"),
                  row.getInt("source_dirty_days"),
                  row.getInt("inferred_points"),
                  row.getBigDecimal("inferred_slope"),
                  row.getBigDecimal("inferred_slope_error")));
        });
    return decisions;
  }

  @Override
  public void upsert(Map<Isin, PriceBasisDecision> decisions, Instant decidedAt) {
    if (decisions.values().stream().anyMatch(decision -> decision.evidenceThrough() == null)) {
      throw new IllegalArgumentException("A decision without evidence is never stored");
    }
    if (decisions.isEmpty()) {
      return;
    }
    OffsetDateTime timestamp = decidedAt.atOffset(ZoneOffset.UTC);
    jdbc.batchUpdate(
        BondYieldSql.UPSERT_PRICE_BASIS,
        decisions.entrySet().stream()
            .sorted(Comparator.comparing(entry -> entry.getKey().value()))
            .map(entry -> parametersOf(entry.getKey(), entry.getValue(), timestamp))
            .toArray(SqlParameterSource[]::new));
  }

  @Override
  public int relabel(Isin isin, PriceBasisDecision decision, Instant computedAt) {
    return jdbc.update(
        BondYieldSql.RELABEL,
        new MapSqlParameterSource()
            .addValue("isin", isin.value())
            .addValue("priceBasis", decision.basis().name())
            .addValue("priceBasisSource", decision.source().name())
            .addValue("computedAt", computedAt.atOffset(ZoneOffset.UTC)));
  }

  private static SqlParameterSource parametersOf(
      Isin isin, PriceBasisDecision decision, OffsetDateTime decidedAt) {
    return new MapSqlParameterSource()
        .addValue("isin", isin.value())
        .addValue("priceBasis", decision.basis().name())
        .addValue("priceBasisSource", decision.source().name())
        .addValue("evidenceThrough", decision.evidenceThrough())
        .addValue("sourceCleanDays", decision.sourceCleanDays())
        .addValue("sourceDirtyDays", decision.sourceDirtyDays())
        .addValue("inferredPoints", decision.inferredPoints())
        .addValue("inferredSlope", decision.inferredSlope())
        .addValue("inferredSlopeError", decision.inferredSlopeError())
        .addValue("calculationVersion", BondYieldCalculator.VERSION)
        .addValue("decidedAt", decidedAt);
  }
}
