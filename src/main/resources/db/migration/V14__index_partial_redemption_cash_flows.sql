-- The screener copy's partial-redemption read (LLD sections 20.9 and 22.1, decision 0011). Built
-- concurrently outside a transaction (its .sql.conf); IF NOT EXISTS lets it run again after a
-- repair (LLD 22.1).
CREATE INDEX CONCURRENTLY IF NOT EXISTS security_cash_flows_partial_redemptions
  ON securities_data.security_cash_flows (isin)
  WHERE upper(btrim(event_type)) = 'PARTIAL REDEMPTION';
