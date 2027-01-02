package com.bondplatform.dataprocessing.screener.adapter.persistence;

import java.time.LocalDate;
import java.util.List;

/**
 * The SQL that seeds the screener's design worst case (LLD section 20.9) set-wise, with {@code
 * generate_series}, so millions of rows take one statement each. Every BSE summary has a yield
 * record (decision 0020), as after the recompute. Every value is derived from the security's number
 * and the day, so a run is repeatable. Summaries are inserted in trade-date order, as daily
 * bhavcopy files write them. Since decision 0024 every security has a bond name, three former
 * issuer names, an industry level, a tax-free text and a CIN, and every summary a short name, at
 * the worst-case lengths of LLD section 20.9. Every summary has its number of trades and turnover,
 * and one security in ten a stored schedule repair on each yield record (decision 0045). After the
 * inserts the tables are vacuumed and analysed, as autovacuum keeps them in production, and a
 * checkpoint is taken so no write-back runs during the loads.
 */
final class LoadSeed {

  private static final String REQUEST = "'00000000-0000-4000-8000-000000000001'";

  /** Decision 0024's worst-case lengths (LLD section 20.9): the longest profiled bond name. */
  static final int BOND_NAME_LENGTH = 95;

  /** Each of the three former issuer names, longer than any profiled one. */
  static final int FORMER_NAME_LENGTH = 100;

  /** The BSE short name, as long as BSE's {@code sc_name}. */
  static final int SHORT_NAME_LENGTH = 12;

  /** The distinct finest industry levels, more than the 26 profiled. */
  static final int INDUSTRY_LEVELS = 30;

  private LoadSeed() {}

  /**
   * Returns the seed statements.
   *
   * @param securities the number of securities, each traded on every trade day
   * @param tradeDays the number of weekday trade days, ending on the anchor
   * @param anchor the latest trade date
   */
  static List<String> statements(int securities, int tradeDays, LocalDate anchor) {
    return List.of(
        """
        INSERT INTO securities_data.securities
          (isin, issuer_name, issuer_ownership_type, redemption_date, collateral_status,
           coupon_rate_value, coupon_rate_unit, seniority_repayment, security_name,
           former_issuer_name_1, former_issuer_name_2, former_issuer_name_3, industry_basic,
           tax_free, issuer_cin, created_at, updated_at)
        SELECT 'INE' || lpad(n::text, 7, '0') || '01',
               'Issuer ' || (n %% 1500),
               CASE WHEN n %% 7 = 0 THEN 'PSU' ELSE 'Private' END,
               DATE '%2$s' + (n %% 3650) - 180,
               CASE WHEN n %% 3 = 0 THEN 'Unsecured' ELSE 'Secured' END,
               6 + (n %% 600) / 100.0, 'PERCENT',
               CASE WHEN n %% 2 = 0 THEN 'Senior' ELSE 'Subordinated' END,
               rpad('BOND ' || n || ' ', %3$d, 'N'),
               rpad('FIRST FORMER ' || n || ' ', %4$d, 'F'),
               rpad('SECOND FORMER ' || n || ' ', %4$d, 'F'),
               rpad('THIRD FORMER ' || n || ' ', %4$d, 'F'),
               'Industry level ' || (n %% %5$d),
               (ARRAY['Yes', 'No', 'Not known'])[1 + n %% 3],
               (ARRAY['L', 'U', 'F'])[1 + n %% 3] || lpad(n::text, 20, '0'),
               now(), now()
        FROM generate_series(1, %1$d) n
        """
            .formatted(securities, anchor, BOND_NAME_LENGTH, FORMER_NAME_LENGTH, INDUSTRY_LEVELS),
        """
        INSERT INTO securities_data.security_daily_market_summaries
          (isin, trade_date, exchange_name, security_code, close_price, traded_volume,
           number_of_trades, turnover, face_value, security_short_name, source_request_id, source_file, source_location,
           created_at, updated_at)
        SELECT 'INE' || lpad(s.n::text, 7, '0') || '01', d.trade_date, 'BSE',
               (900000 + s.n)::text,
               95 + ((s.n * 7 + d.day) %% 1000) / 100.0,
               CASE WHEN (s.n + d.day) %% 50 = 0 THEN NULL
                    ELSE 10 + (s.n * 31 + d.day * 17) %% 5000 END,
               1 + (s.n + d.day) %% 40, 1000000.50 + (s.n * 31 + d.day * 17) %% 5000,
               CASE WHEN s.n %% 5 = 0 THEN 100000 ELSE 1000 END,
               rpad('S' || s.n || '-' || d.day, %5$d, 'Z'),
               %3$s, 'load.csv', '1', now(), now()
        FROM (
          SELECT trade_date, row_number() OVER (ORDER BY trade_date) AS day
          FROM (
            SELECT g::date AS trade_date
            FROM generate_series(DATE '%2$s' - 400, DATE '%2$s', INTERVAL '1 day') g
            WHERE extract(isodow FROM g) < 6
            ORDER BY g DESC
            LIMIT %1$d) last_days
        ) d
        CROSS JOIN generate_series(1, %4$d) AS s(n)
        ORDER BY d.trade_date, s.n
        """
            .formatted(tradeDays, anchor, REQUEST, securities, SHORT_NAME_LENGTH),
        """
        INSERT INTO securities_data.security_ratings
          (id, isin, source_category, rating_agency_name, rating, outlook, rating_date,
           source_request_id, source_file, source_location, first_recorded_at)
        SELECT gen_random_uuid(), 'INE' || lpad(n::text, 7, '0') || '01', 'CURRENT',
               (ARRAY['CRISIL', 'ICRA', 'CARE'])[a],
               (ARRAY['AAA', 'AA+', 'AA', 'AA-', 'A+', 'A', 'BBB+', 'BBB', 'D'])[1 + (n + a) %% 9],
               'Stable', DATE '%2$s' - (n %% 700), %3$s, 'load.json', '$.r', now()
        FROM generate_series(1, %1$d) n
        CROSS JOIN LATERAL generate_series(1, 1 + n %% 3) a
        """
            .formatted(securities, anchor, REQUEST),
        """
        INSERT INTO securities_data.security_cash_flows
          (id, isin, source_category, event_type, due_date, amount_payable,
           source_request_id, source_file, source_location, first_recorded_at)
        SELECT gen_random_uuid(), 'INE' || lpad(n::text, 7, '0') || '01',
               CASE WHEN n %% 2 = 0 THEN 'INTEREST' ELSE 'SCHEDULE' END, 'Interest',
               (DATE '%2$s' - INTERVAL '3 years'
                 + make_interval(months => (n %% 24) + i * (ARRAY[1, 3, 6, 12])[1 + n %% 4]))::date,
               1000 + n %% 100, %3$s, 'load.json', '$.c', now()
        FROM generate_series(1, %1$d) n
        CROSS JOIN LATERAL generate_series(1, 10 + n %% 31) i
        """
            .formatted(securities, anchor, REQUEST),
        """
        INSERT INTO securities_data.security_cash_flows
          (id, isin, source_category, event_type, due_date, amount_payable,
           source_request_id, source_file, source_location, first_recorded_at)
        SELECT gen_random_uuid(), 'INE' || lpad(n::text, 7, '0') || '01', 'SCHEDULE',
               'Partial Redemption', DATE '%2$s' + 400, 250, %3$s, 'load.json', '$.c', now()
        FROM generate_series(25, %1$d, 25) n
        """
            .formatted(securities, anchor, REQUEST),
        """
        INSERT INTO securities_data.security_cash_flows
          (id, isin, source_category, event_type, due_date, amount_payable,
           source_request_id, source_file, source_location, first_recorded_at)
        SELECT gen_random_uuid(), 'INE' || lpad(n::text, 7, '0') || '01', 'SCHEDULE',
               'Interest', (DATE '%2$s' + make_interval(months => i))::date,
               20, %3$s, 'load.json', '$.n', now()
        FROM generate_series(1, %1$d) n
        CROSS JOIN generate_series(1, 110) i
        WHERE n %% 10 < 3
        """
            .formatted(securities, anchor, REQUEST),
        """
        INSERT INTO securities_data.security_yields
          (isin, trade_date, exchange_name, calculation_version, settlement_date, clean_price,
           xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield, vwap_yield_reason,
           schedule_repair, computed_at)
        SELECT d.isin, d.trade_date, d.exchange_name, 1, d.trade_date + 1, d.close_price,
               CASE WHEN substr(d.isin, 4, 7)::int % 10 < 3
                      OR d.close_price::numeric * 100 % 7 = 0 THEN NULL
                    ELSE round(0.05 + (d.close_price - 95) / 100, 12) END,
               CASE WHEN substr(d.isin, 4, 7)::int % 10 < 3 THEN 'OUT_OF_RANGE'
                    WHEN d.close_price::numeric * 100 % 7 = 0 THEN 'NO_CASH_FLOWS' END,
               NULL, 'NO_PRICE', NULL, 'NO_PRICE',
               CASE WHEN substr(d.isin, 4, 7)::int % 10 = 5 THEN
                 '{"frequency":1,"mismatch":{"code":"LONG_PERIOD","dueDate":"2027-01-05"}}'::jsonb
               END,
               now()
        FROM securities_data.security_daily_market_summaries d
        WHERE d.exchange_name = 'BSE'
        ORDER BY d.trade_date, d.isin
        """,
        "VACUUM (ANALYZE) securities_data.securities",
        "VACUUM (ANALYZE) securities_data.security_daily_market_summaries",
        "VACUUM (ANALYZE) securities_data.security_yields",
        "VACUUM (ANALYZE) securities_data.security_ratings",
        "VACUUM (ANALYZE) securities_data.security_cash_flows",
        "CHECKPOINT");
  }
}
