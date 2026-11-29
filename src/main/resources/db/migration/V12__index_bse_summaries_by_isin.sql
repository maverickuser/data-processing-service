-- The screener copy's latest-trade and 12-month volume reads of BSE summaries, answered from the
-- index alone (LLD sections 20.9 and 22.1, decision 0011). Built concurrently, so the worker keeps
-- writing while it is built; this script therefore runs outside a transaction (its .sql.conf), and
-- IF NOT EXISTS lets it run again after a repair (LLD 22.1) without rebuilding a valid index.
CREATE INDEX CONCURRENTLY IF NOT EXISTS security_daily_market_summaries_bse_by_isin
  ON securities_data.security_daily_market_summaries (isin, trade_date DESC)
  INCLUDE (close_price, face_value, traded_volume, security_code)
  WHERE exchange_name = 'BSE';
