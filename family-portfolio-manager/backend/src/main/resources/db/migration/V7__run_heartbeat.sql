-- V7 - Long runs (history back-fill) record a heartbeat; a RUNNING run whose heartbeat stops is
-- released after a few minutes instead of blocking refreshes for hours.
ALTER TABLE market_data_runs ADD COLUMN heartbeat_at TIMESTAMPTZ;
UPDATE market_data_runs SET heartbeat_at = coalesce(finished_at, started_at);
