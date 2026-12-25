package com.bondplatform.dataprocessing.screener.adapter.persistence;

import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The fixed statements of a screener load (LLD section 20.9). Every value is a bound parameter: the
 * anchor date, the universe start, the exclusive start of each volume period's window, all computed
 * in Java, and the as-of date. No statement does date arithmetic.
 */
final class ScreenerSql {

  /** Parameter: the anchor date, the inclusive end of every window. */
  static final String ANCHOR_DATE = "anchor_date";

  /** Parameter: the exclusive start of the universe window, the anchor minus 12 months. */
  static final String UNIVERSE_START = "universe_start";

  /** Parameter: the copy's as-of date. */
  static final String AS_OF_DATE = "as_of_date";

  /**
   * Keeps the load's sort in memory and bounds each statement, for this transaction only, whatever
   * the role's own settings are.
   */
  static final String LOCAL_LIMITS =
      """
      SELECT set_config('work_mem', '32MB', true) AS work_mem,
             set_config('statement_timeout', '10s', true) AS statement_timeout
      """;

  /** The anchor date, from the end of the {@code (trade_date, exchange_name, isin)} index. */
  static final String ANCHOR =
      """
      SELECT max(trade_date) AS anchor_date
      FROM securities_data.security_daily_market_summaries
      WHERE exchange_name = 'BSE'
      """;

  /** Whether the security {@code %s} has a BSE summary in the universe window. */
  private static final String IN_UNIVERSE =
      """
      EXISTS (SELECT 1 FROM securities_data.security_daily_market_summaries u
              WHERE u.isin = %s AND u.exchange_name = 'BSE'
                AND u.trade_date > :universe_start AND u.trade_date <= :anchor_date)
      """;

  /**
   * Statement 1: per universe ISIN, its scalars, its latest BSE summary and the 14 volume sums. For
   * each security, one range read on {@code security_daily_market_summaries_bse_by_isin} over the
   * universe window gives the sums, and a second one the latest summary; a security without a
   * summary in the window is not in the universe. The per-security form keeps both reads on the
   * index: grouping the whole window at once lets the planner scan the table sequentially (LLD
   * section 20.9, I-SCR-15a). A null volume adds nothing. Since decision 0020 a {@code LEFT JOIN}
   * on {@code security_yields}' primary key with the latest summary's key reads its XIRR and that
   * figure's reason, one probe per security; no row leaves both {@code null}. Since decision 0024
   * it also reads the bond name, the former issuer names, the finest industry level, the tax-free
   * text and the CIN from {@code securities}, and the latest summary's BSE short name, which the
   * index does not cover: one heap fetch of that one summary per security.
   */
  static final String UNIVERSE =
      """
      SELECT s.isin, s.issuer_name, s.coupon_rate_value, s.redemption_date,
             s.issuer_ownership_type, s.collateral_status, s.seniority_repayment,
             latest.trade_date, latest.close_price, latest.face_value, latest.traded_volume,
             latest.security_code, y.xirr, y.xirr_reason, y.schedule_repair::text AS schedule_repair,
             s.security_name, latest.security_short_name, s.former_issuer_name_1,
             s.former_issuer_name_2, s.former_issuer_name_3, s.industry_basic, s.tax_free,
             s.issuer_cin, s.allotment_date, s.perpetual_in_nature, s.instrument_type,
             scheduled.found IS NOT NULL AS has_scheduled_cash_flow,
             dated.found IS NOT NULL AS has_dated_cash_flow,
             y.settlement_date, y.clean_price, y.dirty_price, y.price_basis, y.price_basis_source,
             %s
      FROM securities_data.securities s
      CROSS JOIN LATERAL (
        SELECT count(*) AS summaries,
               %s
        FROM securities_data.security_daily_market_summaries d
        WHERE d.isin = s.isin AND d.exchange_name = 'BSE'
          AND d.trade_date > :universe_start AND d.trade_date <= :anchor_date
      ) volumes
      CROSS JOIN LATERAL (
        SELECT l.trade_date, l.close_price, l.face_value, l.traded_volume, l.security_code,
               l.security_short_name
        FROM securities_data.security_daily_market_summaries l
        WHERE l.isin = s.isin AND l.exchange_name = 'BSE' AND l.trade_date <= :anchor_date
        ORDER BY l.trade_date DESC
        LIMIT 1
      ) latest
      LEFT JOIN securities_data.security_yields y
        ON y.isin = s.isin AND y.trade_date = latest.trade_date
       AND y.exchange_name = 'BSE'
      LEFT JOIN LATERAL (
        SELECT 1 AS found FROM securities_data.security_cash_flows f
        WHERE f.isin = s.isin AND f.source_category = 'SCHEDULE'
        LIMIT 1
      ) scheduled ON TRUE
      LEFT JOIN LATERAL (
        SELECT 1 AS found FROM securities_data.security_cash_flows f
        WHERE y.xirr_reason = 'NO_CASH_FLOWS'
          AND f.isin = s.isin AND f.source_category = 'SCHEDULE' AND f.due_date IS NOT NULL
        LIMIT 1
      ) dated ON TRUE
      WHERE volumes.summaries > 0
      ORDER BY s.isin
      """
          .formatted(
              columns(period -> "volumes." + volumeColumn(period)),
              columns(
                  period ->
                      "COALESCE(sum(d.traded_volume) FILTER (WHERE d.trade_date > :%s), 0) AS %s"
                          .formatted(windowStartParameter(period), volumeColumn(period))));

  /**
   * Statement 2: each universe security's current rating per agency, by the rule of LLD section
   * 13.6: the {@code CURRENT} observation with the latest rating date, undated last, then the
   * latest recording time, then the first identifier.
   */
  static final String CURRENT_RATINGS =
      """
      SELECT DISTINCT ON (r.isin, r.rating_agency_name)
             r.isin, r.rating_agency_name, r.rating, r.rating_date, r.outlook, r.first_recorded_at
      FROM securities_data.security_ratings r
      WHERE r.source_category = 'CURRENT'
        AND %s
      ORDER BY r.isin, r.rating_agency_name, r.rating_date DESC NULLS LAST,
               r.first_recorded_at DESC, r.id
      """
          .formatted(IN_UNIVERSE.formatted("r.isin"));

  /**
   * The interest cash flows of {@code s.isin}, matching {@code
   * security_cash_flows_interest_by_due_date}.
   */
  private static final String INTEREST_OF =
      "%1$s.isin = s.isin AND upper(btrim(%1$s.event_type)) = 'INTEREST'"
          + " AND %1$s.due_date IS NOT NULL";

  /**
   * Statement 3: per universe ISIN, its distinct interest dates read on {@code
   * security_cash_flows_interest_by_due_date} (the count capped at 2, up to 5 from the latest one
   * on or before the as-of date, the last 5; each list ascending) and its partial-redemption flag
   * read on {@code security_cash_flows_partial_redemptions}.
   */
  static final String CASH_FLOWS =
      """
      SELECT s.isin,
             (SELECT count(*) FROM (
                SELECT DISTINCT c.due_date FROM securities_data.security_cash_flows c
                WHERE %1$s
                LIMIT 2) capped) AS interest_date_count,
             ARRAY(
               SELECT DISTINCT c.due_date FROM securities_data.security_cash_flows c
               WHERE %1$s
                 AND c.due_date >= COALESCE(
                   (SELECT max(p.due_date) FROM securities_data.security_cash_flows p
                    WHERE %2$s AND p.due_date <= :as_of_date),
                   DATE '-infinity')
               ORDER BY c.due_date
               LIMIT 5) AS dates_from_as_of,
             ARRAY(
               SELECT last.due_date FROM (
                 SELECT DISTINCT c.due_date FROM securities_data.security_cash_flows c
                 WHERE %1$s
                 ORDER BY c.due_date DESC
                 LIMIT 5) last
               ORDER BY last.due_date) AS last_dates,
             EXISTS (SELECT 1 FROM securities_data.security_cash_flows c
                     WHERE c.isin = s.isin
                       AND upper(btrim(c.event_type)) = 'PARTIAL REDEMPTION')
               AS has_partial_redemption
      FROM securities_data.securities s
      WHERE %3$s
      """
          .formatted(
              INTEREST_OF.formatted("c"),
              INTEREST_OF.formatted("p"),
              IN_UNIVERSE.formatted("s.isin"));

  /** Parameter: the securities whose cash flows the no-yield rules read. */
  static final String ISINS = "isins";

  /**
   * The scheduled payments of the bonds whose no-yield rules read them (LLD section 29.3): one
   * index range a bond, sorted a bond at a time. One scan and sort of them all spills to disk.
   */
  static final String SCHEDULED_FLOWS =
      """
      SELECT f.isin, f.event_type, f.due_date, f.record_date, f.amount_payable, f.new_face_value,
             f.first_recorded_at
      FROM unnest(:isins) AS wanted(isin)
      CROSS JOIN LATERAL (
        SELECT c.isin, c.event_type, c.due_date, c.record_date, c.amount_payable, c.new_face_value,
               c.first_recorded_at
        FROM securities_data.security_cash_flows c
        WHERE c.isin = wanted.isin AND c.source_category = 'SCHEDULE'
        ORDER BY c.due_date, c.first_recorded_at, c.id
      ) f
      """;

  private ScreenerSql() {}

  /** Returns the result column of a period's volume sum, such as {@code volume_1w}. */
  static String volumeColumn(VolumePeriod period) {
    return "volume_" + period.wireName().toLowerCase(Locale.ROOT);
  }

  /** Returns the parameter of a period's exclusive window start, such as {@code start_1w}. */
  static String windowStartParameter(VolumePeriod period) {
    return "start_" + period.wireName().toLowerCase(Locale.ROOT);
  }

  private static String columns(Function<VolumePeriod, String> column) {
    return Arrays.stream(VolumePeriod.values())
        .map(column)
        .collect(Collectors.joining(",\n       "));
  }
}
