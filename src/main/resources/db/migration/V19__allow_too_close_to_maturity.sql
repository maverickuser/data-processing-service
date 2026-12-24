-- Too close to maturity (decision 0032; LLD section 27.2): security_yields may hold the reason
-- TOO_CLOSE_TO_MATURITY, with or without a value. Widens six of V15's checks and narrows nothing,
-- so the previous release, which never writes the value, keeps running (decision 0001). No row is
-- rewritten. PostgreSQL named V15's unnamed checks; a wrong name fails here and rolls back the
-- whole script (no IF EXISTS). Replacing a check takes the table's ACCESS EXCLUSIVE lock and scans
-- it once, so the script waits at most 10 seconds for the lock: a busy database fails the
-- deployment with nothing applied, to be rerun in a quiet window.
SET LOCAL lock_timeout = '10s';

ALTER TABLE securities_data.security_yields
  DROP CONSTRAINT security_yields_xirr_reason_check,
  DROP CONSTRAINT security_yields_street_yield_reason_check,
  DROP CONSTRAINT security_yields_vwap_yield_reason_check,
  DROP CONSTRAINT security_yields_check2, -- xirr value with a reason
  DROP CONSTRAINT security_yields_check4, -- street_yield value with a reason
  DROP CONSTRAINT security_yields_check6, -- vwap_yield value with a reason
  ADD CONSTRAINT security_yields_xirr_reason_known CHECK (xirr_reason IN ('NO_PRICE', 'MATURED',
    'NO_CASH_FLOWS', 'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'NOT_CONVERGED',
    'OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY', 'CALCULATION_ERROR')),
  ADD CONSTRAINT security_yields_street_yield_reason_known CHECK (street_yield_reason IN ('NO_PRICE',
    'MATURED', 'NO_CASH_FLOWS', 'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE',
    'IRREGULAR_SCHEDULE', 'NOT_CONVERGED', 'OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY',
    'CALCULATION_ERROR')),
  ADD CONSTRAINT security_yields_vwap_yield_reason_known CHECK (vwap_yield_reason IN ('NO_PRICE',
    'MATURED', 'NO_CASH_FLOWS', 'MISSING_FUTURE_AMOUNTS', 'INCONSISTENT_SCHEDULE', 'NOT_CONVERGED',
    'OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY', 'CALCULATION_ERROR')),
  ADD CONSTRAINT security_yields_xirr_value_reason CHECK (xirr IS NULL OR xirr_reason IS NULL
    OR xirr_reason IN ('OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY')),
  ADD CONSTRAINT security_yields_street_yield_value_reason CHECK (street_yield IS NULL
    OR street_yield_reason IS NULL OR street_yield_reason IN ('OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY')),
  ADD CONSTRAINT security_yields_vwap_yield_value_reason CHECK (vwap_yield IS NULL
    OR vwap_yield_reason IS NULL OR vwap_yield_reason IN ('OUT_OF_RANGE', 'TOO_CLOSE_TO_MATURITY'));
