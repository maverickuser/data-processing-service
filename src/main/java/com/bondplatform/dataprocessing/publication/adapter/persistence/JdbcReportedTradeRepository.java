package com.bondplatform.dataprocessing.publication.adapter.persistence;

import com.bondplatform.dataprocessing.publication.application.ReportedTradeRepository;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

/**
 * Stores reported trades in {@code securities_data.security_reported_trade_summaries} (LLD section
 * 26.1).
 */
@Repository
public class JdbcReportedTradeRepository implements ReportedTradeRepository {

  /** Rows per database round trip; the caller's transaction spans all of them. */
  static final int BATCH_SIZE = 500;

  /** One statement for the whole set; rows are locked in ISIN order, so no lock cycle forms. */
  static final String LOCK_TRACKED =
      """
      SELECT isin FROM securities_data.securities
      WHERE isin = ANY(?::text[])
      ORDER BY isin
      FOR UPDATE
      """;

  static final String UPSERT =
      """
      INSERT INTO securities_data.security_reported_trade_summaries
        (isin, trade_date, exchange_name, security_code, coupon_rate_value, maturity_date,
         last_traded_price, weighted_average_price, weighted_average_yield, turnover_lakh,
         face_value, source_request_id, source_file, source_location, created_at, updated_at)
      VALUES
        (:isin, :tradeDate, :exchangeName, :securityCode, :couponRate, :maturityDate,
         :lastTradedPrice, :weightedAveragePrice, :weightedAverageYield, :turnoverLakh,
         :faceValue, :sourceRequestId, :sourceFile, :sourceLocation, :recordedAt, :recordedAt)
      ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE SET
        security_code = EXCLUDED.security_code,
        coupon_rate_value = EXCLUDED.coupon_rate_value,
        maturity_date = EXCLUDED.maturity_date,
        last_traded_price = EXCLUDED.last_traded_price,
        weighted_average_price = EXCLUDED.weighted_average_price,
        weighted_average_yield = EXCLUDED.weighted_average_yield,
        turnover_lakh = EXCLUDED.turnover_lakh,
        face_value = EXCLUDED.face_value,
        source_request_id = EXCLUDED.source_request_id,
        source_file = EXCLUDED.source_file,
        source_location = EXCLUDED.source_location,
        updated_at = EXCLUDED.updated_at
      """;

  /** Rows are written in key order, so two transactions cannot deadlock on them. */
  private static final Comparator<ReportedTradeSummary> KEY_ORDER =
      Comparator.comparing((ReportedTradeSummary summary) -> summary.isin().value())
          .thenComparing(summary -> summary.tradeDate().value())
          .thenComparing(summary -> summary.exchangeName().value());

  private final NamedParameterJdbcOperations jdbc;

  /** Creates the repository. */
  public JdbcReportedTradeRepository(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Isin> lockTracked(Collection<Isin> isins) {
    if (isins.isEmpty()) {
      return List.of();
    }
    String[] values = isins.stream().map(Isin::value).distinct().toArray(String[]::new);
    return jdbc
        .getJdbcOperations()
        .queryForList(LOCK_TRACKED, String.class, (Object) values)
        .stream()
        .map(Isin::new)
        .toList();
  }

  @Override
  public void upsertAll(Collection<ReportedTradeSummary> summaries, Instant recordedAt) {
    OffsetDateTime timestamp = recordedAt.atOffset(ZoneOffset.UTC);
    List<ReportedTradeSummary> ordered = summaries.stream().sorted(KEY_ORDER).toList();
    for (int start = 0; start < ordered.size(); start += BATCH_SIZE) {
      jdbc.batchUpdate(
          UPSERT,
          ordered.subList(start, Math.min(start + BATCH_SIZE, ordered.size())).stream()
              .map(summary -> parametersOf(summary, timestamp))
              .toArray(SqlParameterSource[]::new));
    }
  }

  private static SqlParameterSource parametersOf(
      ReportedTradeSummary summary, OffsetDateTime recordedAt) {
    return new MapSqlParameterSource()
        .addValue("isin", summary.isin().value())
        .addValue("tradeDate", summary.tradeDate().value())
        .addValue("exchangeName", summary.exchangeName().value())
        .addValue("securityCode", summary.securityCode())
        .addValue("couponRate", summary.couponRate())
        .addValue("maturityDate", summary.maturityDate())
        .addValue("lastTradedPrice", summary.lastTradedPrice())
        .addValue("weightedAveragePrice", summary.weightedAveragePrice())
        .addValue("weightedAverageYield", summary.weightedAverageYield())
        .addValue("turnoverLakh", summary.turnoverLakh())
        .addValue("faceValue", summary.faceValue())
        .addValue("sourceRequestId", summary.source().jobId().value())
        .addValue("sourceFile", summary.source().sourceFile())
        .addValue("sourceLocation", summary.source().location())
        .addValue("recordedAt", recordedAt);
  }
}
