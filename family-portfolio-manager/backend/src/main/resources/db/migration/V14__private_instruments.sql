-- =====================================================================
-- V14 - Private instruments. A security with a market identifier (exchange
-- symbol, AMFI scheme code or ISIN) is public information and stays shared
-- by every family. An instrument a family adds without one (unlisted shares,
-- a private deal) belongs to that family only: household_id is set and no
-- other family, nor the platform administrator, sees it. Existing
-- instruments stay shared.
-- =====================================================================
ALTER TABLE instruments ADD COLUMN household_id BIGINT REFERENCES households (id);
CREATE INDEX ix_instruments_household ON instruments (household_id) WHERE household_id IS NOT NULL;
