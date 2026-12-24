-- The screener data generation (decision 0033; LLD sections 22.1 and 23.5): one counter that the
-- yield recompute advances and the screener copies read. Additive only: the previous release never
-- reads the table (decision 0001). The script waits at most 10 seconds for a lock.
SET LOCAL lock_timeout = '10s';

CREATE TABLE securities_data.screener_data_generation (
  id          BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (id),
  generation  BIGINT NOT NULL CHECK (generation >= 0)
);
INSERT INTO securities_data.screener_data_generation (generation) VALUES (0);

GRANT SELECT ON securities_data.screener_data_generation
  TO processing_reader, processing_yield_recompute;
GRANT UPDATE (generation) ON securities_data.screener_data_generation
  TO processing_yield_recompute;
