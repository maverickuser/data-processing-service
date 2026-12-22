-- Price basis and BSE reported trades (decisions 0027 and 0028; LLD sections 22.1, 23.5 and 26.2).
-- One ordinary transactional script, additive only: the two tables are new and empty, and the two
-- security_yields columns are nullable without a default, so no row is rewritten; the previous
-- release names its columns, ignores the new ones and never reads the new tables (decision 0001).
-- The new CHECKs scan security_yields once under its ACCESS EXCLUSIVE lock and the foreign keys
-- lock securities, so the script waits at most 10 seconds for a lock: a busy database fails the
-- whole transaction, nothing is applied, and the deployment is rerun, instead of queueing every
-- other statement on these tables behind a lock request.
SET LOCAL lock_timeout = '10s';

-- One BSE reported-trades row (the icdm member of the bhavcopy archive, decision 0027).
CREATE TABLE securities_data.security_reported_trade_summaries (
  isin                    TEXT NOT NULL REFERENCES securities_data.securities(isin) ON DELETE RESTRICT,
  trade_date              DATE NOT NULL,
  exchange_name           TEXT NOT NULL,
  security_code           TEXT,
  coupon_rate_value       NUMERIC CHECK (coupon_rate_value >= 0),
  maturity_date           DATE,
  last_traded_price       NUMERIC CHECK (last_traded_price >= 0),
  weighted_average_price  NUMERIC CHECK (weighted_average_price >= 0),
  weighted_average_yield  NUMERIC,
  turnover_lakh           NUMERIC CHECK (turnover_lakh >= 0),
  face_value              NUMERIC CHECK (face_value >= 0),
  source_request_id       UUID NOT NULL,
  source_file             TEXT NOT NULL,
  source_location         TEXT NOT NULL,
  created_at              TIMESTAMPTZ NOT NULL,
  updated_at              TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (isin, trade_date, exchange_name)
);

-- One price-basis decision per bond with the evidence it was made from (decision 0028).
CREATE TABLE securities_data.security_price_bases (
  isin                   TEXT PRIMARY KEY REFERENCES securities_data.securities(isin) ON DELETE RESTRICT,
  price_basis            TEXT NOT NULL CHECK (price_basis IN ('CLEAN', 'DIRTY', 'ACCRETED')),
  price_basis_source     TEXT NOT NULL CHECK (price_basis_source IN ('SOURCE', 'INFERRED', 'DEFAULT')),
  evidence_through       DATE NOT NULL,
  source_clean_days      INTEGER NOT NULL CHECK (source_clean_days >= 0),
  source_dirty_days      INTEGER NOT NULL CHECK (source_dirty_days >= 0),
  inferred_points        INTEGER NOT NULL CHECK (inferred_points >= 0),
  inferred_slope         NUMERIC CHECK (scale(inferred_slope) <= 4),
  inferred_slope_error   NUMERIC CHECK (inferred_slope_error >= 0 AND scale(inferred_slope_error) <= 4),
  calculation_version    INTEGER NOT NULL CHECK (calculation_version >= 2),
  decided_at             TIMESTAMPTZ NOT NULL
);

-- NULL on a version 1 record, set on every version 2 record. The pair check never names
-- calculation_version, so the previous release's version 1 upsert (which names neither column)
-- still succeeds over a row version 2 wrote, leaving the basis columns as they were.
ALTER TABLE securities_data.security_yields
  ADD COLUMN price_basis TEXT CHECK (price_basis IN ('CLEAN', 'DIRTY', 'ACCRETED')),
  ADD COLUMN price_basis_source TEXT CHECK (price_basis_source IN ('SOURCE', 'INFERRED', 'DEFAULT')),
  ADD CONSTRAINT security_yields_price_basis_pair
    CHECK ((price_basis IS NULL) = (price_basis_source IS NULL));

-- The worker and the yield recompute role only; processing_reader gains nothing (section 23.5).
GRANT SELECT, INSERT, UPDATE ON securities_data.security_reported_trade_summaries,
  securities_data.security_price_bases TO processing_worker;
GRANT SELECT ON securities_data.security_reported_trade_summaries TO processing_yield_recompute;
GRANT SELECT, INSERT, UPDATE ON securities_data.security_price_bases TO processing_yield_recompute;
