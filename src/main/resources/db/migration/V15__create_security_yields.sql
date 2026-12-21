-- Bond yield records (decision 0020, LLD sections 22.1 and 24): one row per BSE daily market
-- summary, written inside the publication transactions and by the yield recompute. A plain
-- transactional script: the table is new and empty, so no concurrent build is needed, and the
-- previous release never touches it. The constraints mirror BondYieldRecord, so a record the
-- calculation builds is never refused here and a defect is refused by both.
CREATE TABLE securities_data.security_yields (
  isin                 TEXT NOT NULL,
  trade_date           DATE NOT NULL,
  exchange_name        TEXT NOT NULL,
  calculation_version  INTEGER NOT NULL CHECK (calculation_version >= 1),
  settlement_date      DATE NOT NULL,
  clean_price          NUMERIC CHECK (clean_price >= 0),
  accrued_interest     NUMERIC CHECK (scale(accrued_interest) <= 2),
  dirty_price          NUMERIC,
  vwap_price           NUMERIC CHECK (vwap_price >= 0 AND scale(vwap_price) <= 2),
  street_yield_compounding TEXT CHECK (street_yield_compounding IN
                         ('MONTHLY', 'QUARTERLY', 'HALF_YEARLY', 'YEARLY')),
  xirr                 NUMERIC,
  xirr_reason          TEXT CHECK (xirr_reason IN ('NO_PRICE', 'MATURED', 'NO_CASH_FLOWS',
                         'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'NOT_CONVERGED',
                         'OUT_OF_RANGE', 'CALCULATION_ERROR')),
  street_yield         NUMERIC,
  street_yield_reason  TEXT CHECK (street_yield_reason IN ('NO_PRICE', 'MATURED', 'NO_CASH_FLOWS',
                         'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'IRREGULAR_SCHEDULE',
                         'NOT_CONVERGED', 'OUT_OF_RANGE', 'CALCULATION_ERROR')),
  vwap_yield           NUMERIC,
  vwap_yield_reason    TEXT CHECK (vwap_yield_reason IN ('NO_PRICE', 'MATURED', 'NO_CASH_FLOWS',
                         'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'NOT_CONVERGED',
                         'OUT_OF_RANGE', 'CALCULATION_ERROR')),
  computed_at          TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (isin, trade_date, exchange_name),
  FOREIGN KEY (isin, trade_date, exchange_name)
    REFERENCES securities_data.security_daily_market_summaries (isin, trade_date, exchange_name)
    ON DELETE RESTRICT,
  CHECK (dirty_price IS NULL OR clean_price IS NULL OR accrued_interest IS NULL
         OR dirty_price = clean_price + accrued_interest),
  CHECK (xirr IS NOT NULL OR xirr_reason IS NOT NULL),
  CHECK (xirr IS NULL OR xirr_reason IS NULL OR xirr_reason = 'OUT_OF_RANGE'),
  CHECK (street_yield IS NOT NULL OR street_yield_reason IS NOT NULL),
  CHECK (street_yield IS NULL OR street_yield_reason IS NULL OR street_yield_reason = 'OUT_OF_RANGE'),
  CHECK (vwap_yield IS NOT NULL OR vwap_yield_reason IS NOT NULL),
  CHECK (vwap_yield IS NULL OR vwap_yield_reason IS NULL OR vwap_yield_reason = 'OUT_OF_RANGE')
);

GRANT SELECT, INSERT, UPDATE ON securities_data.security_yields TO processing_worker;
GRANT SELECT ON securities_data.security_yields TO processing_reader;

-- The yield recompute function's login role, created as V5 creates the others (LLD section 23.5):
-- granting rds_iam disables password login in AWS; elsewhere the role has no password until a test
-- or an operator sets one.
DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'processing_yield_recompute') THEN
    CREATE ROLE processing_yield_recompute LOGIN;
  END IF;
  IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'rds_iam') THEN
    GRANT rds_iam TO processing_yield_recompute;
  END IF;
END
$$;

GRANT USAGE ON SCHEMA securities_data TO processing_yield_recompute;
GRANT SELECT ON securities_data.securities, securities_data.security_daily_market_summaries,
  securities_data.security_cash_flows TO processing_yield_recompute;
-- FOR UPDATE needs UPDATE on at least one column of the table; the code never updates it.
GRANT UPDATE (updated_at) ON securities_data.securities TO processing_yield_recompute;
GRANT SELECT, INSERT, UPDATE ON securities_data.security_yields TO processing_yield_recompute;
