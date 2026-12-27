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

import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Checks how the decision adapter binds and maps (U-YLD-23, adapter side). The SQL itself is proven
 * against PostgreSQL in {@code PriceBasisWritePathIT} (I-YLD-10).
 */
class JdbcBondPriceBasesTest {

  private static final Isin FIRST = Isin.of("INE000000001");
  private static final Isin SECOND = Isin.of("INE000000002");
  private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
  private static final PriceBasisDecision DIRTY =
      new PriceBasisDecision(
          PriceBasis.DIRTY,
          PriceBasisSource.INFERRED,
          LocalDate.of(2026, 12, 18),
          1,
          2,
          12,
          new BigDecimal("1.0100"),
          new BigDecimal("0.0500"));

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final JdbcBondPriceBases bases = new JdbcBondPriceBases(jdbc);

  @Test
  void readsNothingForNoBonds() {
    assertThat(bases.decisionsFor(List.of())).isEmpty();
    bases.upsert(Map.of(), NOW);

    verifyNoInteractions(jdbc);
  }

  @Test
  void mapsEveryColumnAndBindsEachIsinOnce() throws SQLException {
    ResultSet row = mock(ResultSet.class);
    when(row.getString("isin")).thenReturn(FIRST.value());
    when(row.getString("price_basis")).thenReturn("DIRTY");
    when(row.getString("price_basis_source")).thenReturn("INFERRED");
    when(row.getObject("evidence_through", LocalDate.class)).thenReturn(LocalDate.of(2026, 12, 18));
    when(row.getInt("source_clean_days")).thenReturn(1);
    when(row.getInt("source_dirty_days")).thenReturn(2);
    when(row.getInt("inferred_points")).thenReturn(12);
    when(row.getBigDecimal("inferred_slope")).thenReturn(new BigDecimal("1.0100"));
    when(row.getBigDecimal("inferred_slope_error")).thenReturn(new BigDecimal("0.0500"));
    doAnswer(
            call -> {
              ((RowCallbackHandler) call.getArgument(2)).processRow(row);
              return null;
            })
        .when(jdbc)
        .query(
            eq(BondYieldSql.PRICE_BASES),
            any(SqlParameterSource.class),
            any(RowCallbackHandler.class));

    Map<Isin, PriceBasisDecision> read = bases.decisionsFor(List.of(FIRST, SECOND, FIRST));

    assertThat(read).containsExactly(Map.entry(FIRST, DIRTY));
    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc)
        .query(eq(BondYieldSql.PRICE_BASES), bound.capture(), any(RowCallbackHandler.class));
    assertThat((String[]) bound.getValue().getValue("isins"))
        .containsExactly(FIRST.value(), SECOND.value());
  }

  @Test
  void upsertsOneBatchInIsinOrderWithTheCalculationVersion() {
    Map<Isin, PriceBasisDecision> decisions = new LinkedHashMap<>();
    decisions.put(SECOND, DIRTY);
    decisions.put(FIRST, DIRTY);

    bases.upsert(decisions, NOW);

    ArgumentCaptor<SqlParameterSource[]> batch =
        ArgumentCaptor.forClass(SqlParameterSource[].class);
    verify(jdbc).batchUpdate(eq(BondYieldSql.UPSERT_PRICE_BASIS), batch.capture());
    SqlParameterSource[] rows = batch.getValue();
    assertThat(rows).hasSize(2);
    assertThat(rows[0].getValue("isin")).isEqualTo(FIRST.value());
    assertThat(rows[1].getValue("isin")).isEqualTo(SECOND.value());
    assertThat(rows[0].getValue("priceBasis")).isEqualTo("DIRTY");
    assertThat(rows[0].getValue("priceBasisSource")).isEqualTo("INFERRED");
    assertThat(rows[0].getValue("evidenceThrough")).isEqualTo(LocalDate.of(2026, 12, 18));
    assertThat(rows[0].getValue("sourceCleanDays")).isEqualTo(1);
    assertThat(rows[0].getValue("sourceDirtyDays")).isEqualTo(2);
    assertThat(rows[0].getValue("inferredPoints")).isEqualTo(12);
    assertThat(rows[0].getValue("inferredSlope")).isEqualTo(new BigDecimal("1.0100"));
    assertThat(rows[0].getValue("inferredSlopeError")).isEqualTo(new BigDecimal("0.0500"));
    assertThat(rows[0].getValue("calculationVersion")).isEqualTo(6);
    assertThat(rows[0].getValue("decidedAt"))
        .isEqualTo(OffsetDateTime.parse("2026-12-23T10:00:00Z"));
  }

  @Test
  void refusesDecisionWithoutEvidence() {
    assertThatThrownBy(() -> bases.upsert(Map.of(FIRST, PriceBasisDecision.cleanDefault()), NOW))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(jdbc);
  }

  @Test
  void relabelsTheBondsRecordsOfTheBasisAndReturnsTheCount() {
    when(jdbc.update(eq(BondYieldSql.RELABEL), any(SqlParameterSource.class))).thenReturn(3);

    int relabelled = bases.relabel(FIRST, DIRTY, NOW);

    assertThat(relabelled).isEqualTo(3);
    ArgumentCaptor<SqlParameterSource> bound = ArgumentCaptor.forClass(SqlParameterSource.class);
    verify(jdbc).update(eq(BondYieldSql.RELABEL), bound.capture());
    assertThat(bound.getValue().getValue("isin")).isEqualTo(FIRST.value());
    assertThat(bound.getValue().getValue("priceBasis")).isEqualTo("DIRTY");
    assertThat(bound.getValue().getValue("priceBasisSource")).isEqualTo("INFERRED");
    assertThat(bound.getValue().getValue("computedAt"))
        .isEqualTo(OffsetDateTime.parse("2026-12-23T10:00:00Z"));
  }
}
