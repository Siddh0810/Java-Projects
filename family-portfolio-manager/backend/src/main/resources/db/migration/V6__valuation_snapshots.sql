-- =====================================================================
-- V6 - Valuation snapshots (Phase 5): one row per family member per
-- weekday with the portfolio's value and cumulative P&L as of that day.
-- Derived data: always rebuildable from the ledger and stored prices.
-- =====================================================================

CREATE TABLE member_daily_values (
    family_member_id   BIGINT        NOT NULL REFERENCES family_members (id),
    value_date         DATE          NOT NULL,
    invested_base      NUMERIC(24,4) NOT NULL,   -- cost basis of all open positions
    priced_cost_base   NUMERIC(24,4) NOT NULL,   -- cost basis of positions that had a usable price
    market_value_base  NUMERIC(24,4) NOT NULL,   -- priced positions only; unpriced ones are counted, never valued at zero
    realized_pnl_base  NUMERIC(24,4) NOT NULL,   -- cumulative to this day
    income_base        NUMERIC(24,4) NOT NULL,   -- cumulative, positions + account-level
    expensed_base      NUMERIC(24,4) NOT NULL,   -- cumulative, positions + account-level fees/taxes
    open_positions     INT           NOT NULL,
    unpriced_positions INT           NOT NULL,
    stale_positions    INT           NOT NULL,
    computed_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (family_member_id, value_date)
);
CREATE INDEX ix_mdv_date ON member_daily_values (value_date);

-- Members whose daily values must be recomputed from from_date onwards (ledger or price changes).
CREATE TABLE snapshot_dirty (
    family_member_id BIGINT      PRIMARY KEY REFERENCES family_members (id),
    from_date        DATE        NOT NULL,
    marked_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
