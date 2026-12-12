-- =====================================================================
-- V4 - Market data providers (Phase 4): refresh run history and a
-- per-instrument provider symbol override.
-- =====================================================================

-- Some providers use a different ticker than the exchange symbol (e.g. a BSE scrip code).
ALTER TABLE instruments ADD COLUMN provider_symbol VARCHAR(60);

CREATE TABLE market_data_runs (
    id            BIGSERIAL PRIMARY KEY,
    run_type      VARCHAR(20)  NOT NULL,          -- PRICES, FX, BACKFILL
    trigger_type  VARCHAR(20)  NOT NULL,          -- SCHEDULED, MANUAL
    status        VARCHAR(20)  NOT NULL,          -- RUNNING, SUCCEEDED, PARTIAL, FAILED, ABANDONED
    started_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ,
    requested     INT NOT NULL DEFAULT 0,
    updated       INT NOT NULL DEFAULT 0,
    unchanged     INT NOT NULL DEFAULT 0,
    failed        INT NOT NULL DEFAULT 0,
    unsupported   INT NOT NULL DEFAULT 0,
    messages      JSONB,
    started_by    BIGINT REFERENCES users (id),
    CONSTRAINT ck_mdr_status CHECK (status IN ('RUNNING', 'SUCCEEDED', 'PARTIAL', 'FAILED', 'ABANDONED'))
);
CREATE INDEX ix_mdr_started ON market_data_runs (started_at DESC);
-- At most one refresh runs at a time across all application instances.
CREATE UNIQUE INDEX ux_mdr_single_running ON market_data_runs ((1)) WHERE status = 'RUNNING';
