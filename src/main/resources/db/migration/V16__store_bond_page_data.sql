-- Bond page data (decisions 0022, 0023 and 0026; LLD sections 15.3, 15.7, 15.8, 22.1, 23.5 and 25.7).
-- One ordinary transactional script, additive only: every added column is nullable without a
-- default, so PostgreSQL 16 changes only the catalogue and rewrites no row; the new table is new and
-- empty, so its unique index is built here without CONCURRENTLY. The previous release names its
-- columns, ignores the new ones and never reads the new table (decision 0001).

-- NSDL's bond page fields of section 15.3, all text as sent (trimmed) except the three dates.
ALTER TABLE securities_data.securities
  ADD COLUMN security_name TEXT, ADD COLUMN former_issuer_name_1 TEXT,
  ADD COLUMN former_issuer_name_2 TEXT, ADD COLUMN former_issuer_name_3 TEXT,
  ADD COLUMN issuer_cin TEXT, ADD COLUMN issuer_nature TEXT,
  ADD COLUMN industry_macro TEXT, ADD COLUMN industry_sector TEXT,
  ADD COLUMN industry TEXT, ADD COLUMN industry_basic TEXT,
  ADD COLUMN issue_mode TEXT, ADD COLUMN tax_free TEXT, ADD COLUMN income_tax_section TEXT,
  ADD COLUMN subscription_opening_date DATE, ADD COLUMN subscription_scheduled_closing_date DATE,
  ADD COLUMN subscription_actual_closing_date DATE, ADD COLUMN guarantee_status TEXT,
  ADD COLUMN redemption_type TEXT, ADD COLUMN defaulted_redemption TEXT,
  ADD COLUMN call_option_dates TEXT, ADD COLUMN call_option_deadline TEXT,
  ADD COLUMN call_option_notice TEXT, ADD COLUMN call_option_price_basis TEXT,
  ADD COLUMN put_option_dates TEXT, ADD COLUMN put_option_deadline TEXT,
  ADD COLUMN put_option_notice TEXT, ADD COLUMN put_option_price_basis TEXT;

-- BSE's sc_name, trimmed (decision 0023).
ALTER TABLE securities_data.security_daily_market_summaries ADD COLUMN security_short_name TEXT;

-- The guarantees of creditEnhancement.guaranteeDetails (section 15.8): append-only like the other
-- collections, one row per distinct entry, empty values comparing equal.
CREATE TABLE securities_data.security_guarantees (
  id                UUID PRIMARY KEY,
  isin              TEXT NOT NULL REFERENCES securities_data.securities(isin) ON DELETE RESTRICT,
  guaranteed_by     TEXT,
  guarantee_nature  TEXT,
  other_details     TEXT,
  guarantee_percent NUMERIC CHECK (guarantee_percent >= 0),
  source_request_id UUID NOT NULL,
  source_file       TEXT NOT NULL,
  source_location   TEXT NOT NULL,
  first_recorded_at TIMESTAMPTZ NOT NULL
);
CREATE UNIQUE INDEX security_guarantees_identity ON securities_data.security_guarantees
  (isin, guaranteed_by, guarantee_nature, other_details, guarantee_percent) NULLS NOT DISTINCT;

-- SELECT because an ON CONFLICT target reads the columns it names.
GRANT SELECT, INSERT ON securities_data.security_guarantees TO processing_worker;
GRANT SELECT ON securities_data.security_guarantees TO processing_reader;

-- The source reprocess function's login role (section 23.5), created as V5 and V15 create the
-- others: granting rds_iam disables password login in AWS; elsewhere the role has no password until
-- a test or an operator sets one.
DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'processing_reprocess') THEN
    CREATE ROLE processing_reprocess LOGIN;
  END IF;
  IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'rds_iam') THEN
    GRANT rds_iam TO processing_reprocess;
  END IF;
END
$$;

GRANT USAGE ON SCHEMA data_processing, securities_data TO processing_reprocess;
-- Readmits stored jobs with their dispatch events (section 25.3).
GRANT SELECT, INSERT ON data_processing.ingestion_requests TO processing_reprocess;
GRANT SELECT, INSERT, UPDATE ON data_processing.outbox_events TO processing_reprocess;
-- The refetch list (section 25.4): the summaries, and three columns of the securities only.
GRANT SELECT ON securities_data.security_daily_market_summaries TO processing_reprocess;
GRANT SELECT (isin, security_name, industry_basic) ON securities_data.securities
  TO processing_reprocess;
