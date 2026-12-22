package com.bondplatform.dataprocessing.publication.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

/**
 * Checks what the repository sends to JDBC. Whether the SQL does what it should is proven against
 * PostgreSQL in {@code PublishReportedTradesIT}.
 */
class JdbcReportedTradeRepositoryTest {

  private static final Instant RECORDED_AT = Instant.parse("2026-10-01T15:00:00Z");
  private static final JobId REQUEST = JobId.parse("0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10");

  private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
  private final JdbcOperations plain = mock(JdbcOperations.class);
  private final JdbcReportedTradeRepository repository = new JdbcReportedTradeRepository(jdbc);

  @Test
  void locksTheDistinctIsinsInOneStatementAndReturnsThoseThatExist() {
    when(jdbc.getJdbcOperations()).thenReturn(plain);
    when(plain.queryForList(eq(JdbcReportedTradeRepository.LOCK_TRACKED), eq(String.class), any()))
        .thenReturn(List.of("INE090A08UF5"));

    List<Isin> tracked =
        repository.lockTracked(
            List.of(Isin.of("INE530L07AS4"), Isin.of("INE090A08UF5"), Isin.of("INE530L07AS4")));

    ArgumentCaptor<Object> isins = ArgumentCaptor.forClass(Object.class);
    verify(plain)
        .queryForList(
            eq(JdbcReportedTradeRepository.LOCK_TRACKED), eq(String.class), isins.capture());
    assertThat((String[]) isins.getValue()).containsExactly("INE530L07AS4", "INE090A08UF5");
    assertThat(tracked).containsExactly(Isin.of("INE090A08UF5"));
    assertThat(JdbcReportedTradeRepository.LOCK_TRACKED).contains("ORDER BY isin", "FOR UPDATE");
  }

  @Test
  void locksNothingForAnEmptyFile() {
    assertThat(repository.lockTracked(List.of())).isEmpty();

    verifyNoInteractions(jdbc);
  }

  @Test
  void bindsEveryColumn() {
    ReportedTradeSummary summary =
        new ReportedTradeSummary(
            Isin.of("INE090A08UF5"),
            TradeDate.parseIso("2026-10-01"),
            ExchangeName.of("BSE"),
            "667IBL28",
            new BigDecimal("6.6700"),
            LocalDate.of(2028, 11, 26),
            new BigDecimal("97.9932"),
            new BigDecimal("97.9900"),
            new BigDecimal("7.6900"),
            new BigDecimal("20000.00"),
            new BigDecimal("1000000.00"),
            new SourceReference(REQUEST, "BSE_icdm01102026.csv", "2"));

    repository.upsertAll(List.of(summary), RECORDED_AT);

    SqlParameterSource bound = batches(1).get(0)[0];
    assertThat(bound.getValue("isin")).isEqualTo("INE090A08UF5");
    assertThat(bound.getValue("tradeDate")).isEqualTo(LocalDate.of(2026, 10, 1));
    assertThat(bound.getValue("exchangeName")).isEqualTo("BSE");
    assertThat(bound.getValue("securityCode")).isEqualTo("667IBL28");
    assertThat(bound.getValue("couponRate")).isEqualTo(new BigDecimal("6.6700"));
    assertThat(bound.getValue("maturityDate")).isEqualTo(LocalDate.of(2028, 11, 26));
    assertThat(bound.getValue("lastTradedPrice")).isEqualTo(new BigDecimal("97.9932"));
    assertThat(bound.getValue("weightedAveragePrice")).isEqualTo(new BigDecimal("97.9900"));
    assertThat(bound.getValue("weightedAverageYield")).isEqualTo(new BigDecimal("7.6900"));
    assertThat(bound.getValue("turnoverLakh")).isEqualTo(new BigDecimal("20000.00"));
    assertThat(bound.getValue("faceValue")).isEqualTo(new BigDecimal("1000000.00"));
    assertThat(bound.getValue("sourceRequestId")).isEqualTo(REQUEST.value());
    assertThat(bound.getValue("sourceFile")).isEqualTo("BSE_icdm01102026.csv");
    assertThat(bound.getValue("sourceLocation")).isEqualTo("2");
    assertThat(bound.getValue("recordedAt")).isEqualTo(RECORDED_AT.atOffset(ZoneOffset.UTC));
  }

  @Test
  void writesInKeyOrderInBatchesOfFiveHundred() {
    List<ReportedTradeSummary> summaries = new ArrayList<>();
    for (int index = 1_000; index >= 0; index--) {
      summaries.add(identityOnly(index));
    }

    repository.upsertAll(summaries, RECORDED_AT);

    List<SqlParameterSource[]> batches = batches(3);
    assertThat(batches).extracting(batch -> batch.length).containsExactly(500, 500, 1);
    assertThat(batches.get(0)[0].getValue("isin")).isEqualTo("TEST00000000");
    assertThat(batches.get(2)[0].getValue("isin")).isEqualTo("TEST00001000");
    assertThat(batches.get(0)[0].hasValue("weightedAveragePrice")).isTrue();
    assertThat(batches.get(0)[0].getValue("weightedAveragePrice")).isNull();
  }

  @Test
  void statementReplacesEveryValueButKeepsTheCreationTime() {
    String update =
        JdbcReportedTradeRepository.UPSERT.substring(
            JdbcReportedTradeRepository.UPSERT.indexOf("DO UPDATE SET"));

    assertThat(JdbcReportedTradeRepository.UPSERT)
        .contains("ON CONFLICT (isin, trade_date, exchange_name)");
    assertThat(update)
        .contains(
            "security_code = EXCLUDED.security_code",
            "coupon_rate_value = EXCLUDED.coupon_rate_value",
            "maturity_date = EXCLUDED.maturity_date",
            "last_traded_price = EXCLUDED.last_traded_price",
            "weighted_average_price = EXCLUDED.weighted_average_price",
            "weighted_average_yield = EXCLUDED.weighted_average_yield",
            "turnover_lakh = EXCLUDED.turnover_lakh",
            "face_value = EXCLUDED.face_value",
            "source_request_id = EXCLUDED.source_request_id",
            "source_file = EXCLUDED.source_file",
            "source_location = EXCLUDED.source_location",
            "updated_at = EXCLUDED.updated_at")
        .doesNotContain("created_at");
  }

  private List<SqlParameterSource[]> batches(int expected) {
    ArgumentCaptor<SqlParameterSource[]> batch =
        ArgumentCaptor.forClass(SqlParameterSource[].class);
    verify(jdbc, times(expected))
        .batchUpdate(eq(JdbcReportedTradeRepository.UPSERT), batch.capture());
    return batch.getAllValues();
  }

  private static ReportedTradeSummary identityOnly(int index) {
    return new ReportedTradeSummary(
        Isin.of("TEST%08d".formatted(index)),
        TradeDate.parseIso("2026-10-01"),
        ExchangeName.of("BSE"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        new SourceReference(REQUEST, "BSE_icdm01102026.csv", String.valueOf(index + 2)));
  }
}
