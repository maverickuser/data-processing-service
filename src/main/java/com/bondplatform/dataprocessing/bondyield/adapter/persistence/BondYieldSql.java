package com.bondplatform.dataprocessing.bondyield.adapter.persistence;

/**
 * The fixed statements of the yield adapters (LLD section 24.1). Every value is a bound parameter.
 * The recompute role runs all of them, so each reads only what its grants allow (LLD section 23.5):
 * {@code securities}, {@code security_daily_market_summaries}, {@code security_cash_flows} and
 * {@code security_yields}.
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

  /** The dates of the listed bonds, by primary key. */
  static final String SECURITY_DATES =
      """
      SELECT isin, allotment_date, redemption_date
      FROM securities_data.securities
      WHERE isin = ANY(:isins)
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
         price_basis, price_basis_source, computed_at)
      VALUES
        (:isin, :tradeDate, :exchangeName, :calculationVersion, :settlementDate, :cleanPrice,
         :accruedInterest, :dirtyPrice, :vwapPrice, :streetYieldCompounding,
         :xirr, :xirrReason, :streetYield, :streetYieldReason, :vwapYield, :vwapYieldReason,
         :priceBasis, :priceBasisSource, :computedAt)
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
        computed_at = EXCLUDED.computed_at
      """;

  private BondYieldSql() {}
}
