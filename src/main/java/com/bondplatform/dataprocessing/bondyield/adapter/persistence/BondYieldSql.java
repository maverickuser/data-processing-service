package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

/**
 * The fixed statements of the yield adapters (LLD section 24.1). Every value is a bound parameter.
 * The recompute role runs all of them, so each reads only what its grants allow (LLD section 23.5):
 * {@code securities}, {@code security_daily_market_summaries}, {@code security_cash_flows}, {@code
 * security_reported_trade_summaries}, {@code security_price_bases} and {@code security_yields}.
 */
final class BondYieldSql {

  /** The row lock of the recompute and of the publications, a statement of its own. */
  static final String LOCK_SECURITY =
      "SELECT isin FROM securities_data.securities WHERE isin = :isin FOR UPDATE";

  /** Limits the lock wait of the current transaction only ({@code is_local} true). */
  static final String LIMIT_LOCK_WAIT = "SELECT set_config('lock_timeout', :timeout, true)";

  /** Scheduled cash flows of the listed bonds, on the unique index that leads with {@code isin}. */
  static final String SCHEDULED_CASH_FLOWS =
      """
      SELECT isin, event_type, due_date, record_date, amount_payable, new_face_value,
             first_recorded_at
      FROM securities_data.security_cash_flows
      WHERE isin = ANY(:isins) AND source_category = 'SCHEDULE'
      ORDER BY isin, due_date, first_recorded_at, id
      """;

  /**
   * The dates, the stored coupon rate (percent) and the coupon terms of LLD section 28.1 of the
   * listed bonds, by primary key.
   */
  static final String SECURITY_INPUTS =
      """
      SELECT isin, allotment_date, redemption_date, coupon_rate_value, coupon_basis,
             coupon_rate_text, coupon_reset_text, interest_frequency_text, day_count_convention,
             step_up_available, step_down_available, redemption_premium, perpetual_in_nature,
             instrument_description, coupon_type, redemption_type, original_face_value
      FROM securities_data.securities
      WHERE isin = ANY(:isins)
      """;

  /**
   * The evidence windows of the listed bonds (LLD section 26.6): each bond's BSE summaries after
   * its own latest BSE trade date less 12 months, with the reported price of the day. It reads the
   * V12 index and the reported trades' primary key.
   */
  static final String EVIDENCE_WINDOWS =
      """
      SELECT s.isin, s.trade_date, s.close_price, s.face_value, s.traded_volume,
             s.number_of_trades, r.weighted_average_price
      FROM securities_data.security_daily_market_summaries s
      JOIN (SELECT isin, max(trade_date) AS latest
            FROM securities_data.security_daily_market_summaries
            WHERE exchange_name = 'BSE' AND isin = ANY(:isins) GROUP BY isin) l ON l.isin = s.isin
      LEFT JOIN securities_data.security_reported_trade_summaries r
        ON r.isin = s.isin AND r.trade_date = s.trade_date AND r.exchange_name = 'BSE'
      WHERE s.exchange_name = 'BSE' AND s.isin = ANY(:isins)
        AND s.trade_date > (l.latest - INTERVAL '12 months')
      ORDER BY s.isin, s.trade_date
      """;

  /** One bond's BSE summaries after a date (or all), oldest first. */
  static final String BSE_SUMMARIES =
      """
      SELECT isin, trade_date, exchange_name, close_price, face_value, traded_volume, turnover
      FROM securities_data.security_daily_market_summaries
      WHERE isin = :isin AND exchange_name = 'BSE'
        AND (CAST(:fromExclusive AS date) IS NULL OR trade_date > :fromExclusive)
      ORDER BY trade_date
      """;

  /** The ISINs with a BSE summary after an ISIN (or from the start), in ascending order. */
  static final String ISINS_WITH_BSE_SUMMARIES =
      """
      SELECT DISTINCT isin
      FROM securities_data.security_daily_market_summaries
      WHERE exchange_name = 'BSE' AND (CAST(:afterIsin AS text) IS NULL OR isin > :afterIsin)
      ORDER BY isin
      LIMIT :limit
      """;

  /** The latest BSE trade date. */
  static final String ANCHOR_DATE =
      """
      SELECT max(trade_date) AS anchor_date
      FROM securities_data.security_daily_market_summaries
      WHERE exchange_name = 'BSE'
      """;

  /** Inserts a record or replaces the stored one of the same key. */
  static final String UPSERT =
      """
      INSERT INTO securities_data.security_yields
        (isin, trade_date, exchange_name, calculation_version, settlement_date, clean_price,
         accrued_interest, dirty_price, vwap_price, street_yield_compounding,
         xirr, xirr_reason, street_yield, street_yield_reason, vwap_yield, vwap_yield_reason,
         price_basis, price_basis_source, computed_at, schedule_repair)
      VALUES
        (:isin, :tradeDate, :exchangeName, :calculationVersion, :settlementDate, :cleanPrice,
         :accruedInterest, :dirtyPrice, :vwapPrice, :streetYieldCompounding,
         :xirr, :xirrReason, :streetYield, :streetYieldReason, :vwapYield, :vwapYieldReason,
         :priceBasis, :priceBasisSource, :computedAt, CAST(:scheduleRepair AS jsonb))
      ON CONFLICT (isin, trade_date, exchange_name) DO UPDATE SET
        calculation_version = EXCLUDED.calculation_version,
        settlement_date = EXCLUDED.settlement_date,
        clean_price = EXCLUDED.clean_price,
        accrued_interest = EXCLUDED.accrued_interest,
        dirty_price = EXCLUDED.dirty_price,
        vwap_price = EXCLUDED.vwap_price,
        street_yield_compounding = EXCLUDED.street_yield_compounding,
        xirr = EXCLUDED.xirr,
        xirr_reason = EXCLUDED.xirr_reason,
        street_yield = EXCLUDED.street_yield,
        street_yield_reason = EXCLUDED.street_yield_reason,
        vwap_yield = EXCLUDED.vwap_yield,
        price_basis = EXCLUDED.price_basis,
        price_basis_source = EXCLUDED.price_basis_source,
        vwap_yield_reason = EXCLUDED.vwap_yield_reason,
        computed_at = EXCLUDED.computed_at,
        schedule_repair = EXCLUDED.schedule_repair
      """;

  /** The stored price basis decisions of the listed bonds, by primary key (LLD section 26.6). */
  static final String PRICE_BASES =
      """
      SELECT isin, price_basis, price_basis_source, evidence_through, source_clean_days,
             source_dirty_days, inferred_points, inferred_slope, inferred_slope_error
      FROM securities_data.security_price_bases
      WHERE isin = ANY(:isins)
      """;

  /** Inserts a bond's decision or replaces its stored one. */
  static final String UPSERT_PRICE_BASIS =
      """
      INSERT INTO securities_data.security_price_bases
        (isin, price_basis, price_basis_source, evidence_through, source_clean_days,
         source_dirty_days, inferred_points, inferred_slope, inferred_slope_error,
         calculation_version, decided_at)
      VALUES
        (:isin, :priceBasis, :priceBasisSource, :evidenceThrough, :sourceCleanDays,
         :sourceDirtyDays, :inferredPoints, :inferredSlope, :inferredSlopeError,
         :calculationVersion, :decidedAt)
      ON CONFLICT (isin) DO UPDATE SET
        price_basis = EXCLUDED.price_basis,
        price_basis_source = EXCLUDED.price_basis_source,
        evidence_through = EXCLUDED.evidence_through,
        source_clean_days = EXCLUDED.source_clean_days,
        source_dirty_days = EXCLUDED.source_dirty_days,
        inferred_points = EXCLUDED.inferred_points,
        inferred_slope = EXCLUDED.inferred_slope,
        inferred_slope_error = EXCLUDED.inferred_slope_error,
        calculation_version = EXCLUDED.calculation_version,
        decided_at = EXCLUDED.decided_at
      """;

  /** Relabels a bond's BSE records of one basis that name another source (LLD section 26.5). */
  static final String RELABEL =
      """
      UPDATE securities_data.security_yields
      SET price_basis_source = :priceBasisSource, computed_at = :computedAt
      WHERE isin = :isin AND exchange_name = 'BSE' AND price_basis = :priceBasis
        AND price_basis_source <> :priceBasisSource
      """;

  private BondYieldSql() {}
}
