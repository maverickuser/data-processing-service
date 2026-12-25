-- Schedule repair (decision 0038; LLD section 28.5): the ten terms of a security, the stored repair
-- of a yield record, and the reason SCHEDULE_DIFFERS_FROM_TERMS. Only adds nullable columns and
-- widens the three reason lists (the value-with-reason checks are recreated unchanged), so the
-- previous release, which writes none of these, keeps running (decision 0001). No row is
-- rewritten. Both tables are locked ACCESS EXCLUSIVE and security_yields is scanned once, so the
-- script waits at most 10 seconds for each lock: a busy database fails the deployment with nothing
-- applied, to be rerun in a quiet window.
SET LOCAL lock_timeout = '10s';

ALTER TABLE securities_data.securities
  ADD COLUMN coupon_basis TEXT,
  ADD COLUMN coupon_rate_text TEXT,
  ADD COLUMN coupon_reset_text TEXT,
  ADD COLUMN interest_frequency_text TEXT,
  ADD COLUMN day_count_convention TEXT,
  ADD COLUMN step_up_available TEXT,
  ADD COLUMN step_down_available TEXT,
  ADD COLUMN redemption_premium TEXT,
  ADD COLUMN perpetual_in_nature TEXT,
  ADD COLUMN instrument_description TEXT;

ALTER TABLE securities_data.security_yields
  ADD COLUMN schedule_repair JSONB,
  DROP CONSTRAINT security_yields_xirr_reason_known,
  DROP CONSTRAINT security_yields_street_yield_reason_known,
  DROP CONSTRAINT security_yields_vwap_yield_reason_known,
  DROP CONSTRAINT security_yields_xirr_value_reason,
  DROP CONSTRAINT security_yields_street_yield_value_reason,
  DROP CONSTRAINT security_yields_vwap_yield_value_reason,
  ADD CONSTRAINT security_yields_xirr_reason_known CHECK (xirr_reason IN ('NO_PRICE', 'MATURED',
    'NO_CASH_FLOWS', 'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'NOT_CONVERGED',
    'OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY',
    'SCHEDULE_DIFFERS_FROM_TERMS', 'CALCULATION_ERROR')),
  ADD CONSTRAINT security_yields_street_yield_reason_known CHECK (street_yield_reason IN ('NO_PRICE',
    'MATURED', 'NO_CASH_FLOWS', 'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE',
    'IRREGULAR_SCHEDULE', 'NOT_CONVERGED', 'OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY',
    'SCHEDULE_DIFFERS_FROM_TERMS', 'CALCULATION_ERROR')),
  ADD CONSTRAINT security_yields_vwap_yield_reason_known CHECK (vwap_yield_reason IN ('NO_PRICE',
    'MATURED', 'NO_CASH_FLOWS', 'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'NOT_CONVERGED',
    'OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY',
    'SCHEDULE_DIFFERS_FROM_TERMS', 'CALCULATION_ERROR')),
  ADD CONSTRAINT security_yields_xirr_value_reason CHECK (xirr IS NULL OR xirr_reason IS NULL
    OR xirr_reason IN ('OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY')),
  ADD CONSTRAINT security_yields_street_yield_value_reason CHECK (street_yield IS NULL
    OR street_yield_reason IS NULL OR street_yield_reason IN ('OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY')),
  ADD CONSTRAINT security_yields_vwap_yield_value_reason CHECK (vwap_yield IS NULL
    OR vwap_yield_reason IS NULL OR vwap_yield_reason IN ('OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY'));
