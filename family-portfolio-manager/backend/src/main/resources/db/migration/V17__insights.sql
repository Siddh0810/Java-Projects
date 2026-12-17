-- =====================================================================
-- V17 - Insights. Each family keeps its own inputs, private to it:
--   * fund portfolio disclosures it uploaded (for look-through and overlap),
--   * its target asset mix (allocation and rebalancing),
--   * expense ratios it entered for funds (cost check),
--   * goals and the investments set aside for them.
-- Everything else (gains, lots, prices) already exists and is only read.
-- =====================================================================

-- A fund's published monthly portfolio, as uploaded by one family. One current disclosure per fund per family.
CREATE TABLE fund_disclosures (
    id             BIGSERIAL PRIMARY KEY,
    household_id   BIGINT       NOT NULL REFERENCES households (id),
    instrument_id  BIGINT       NOT NULL REFERENCES instruments (id),
    as_of          DATE         NOT NULL,
    file_name      VARCHAR(255),
    total_weight   NUMERIC(9, 4) NOT NULL,
    uploaded_by    BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_fund_disclosure UNIQUE (household_id, instrument_id)
);
CREATE TABLE fund_disclosure_lines (
    id             BIGSERIAL PRIMARY KEY,
    disclosure_id  BIGINT       NOT NULL REFERENCES fund_disclosures (id) ON DELETE CASCADE,
    isin           VARCHAR(12),
    name           VARCHAR(250) NOT NULL,
    sector         VARCHAR(150),
    weight_pct     NUMERIC(9, 4) NOT NULL
);
CREATE INDEX ix_disclosure_lines ON fund_disclosure_lines (disclosure_id);

-- Target asset mix. Asset classes: EQUITY, DEBT, HYBRID, GOLD, REAL_ESTATE, CASH, OTHER.
CREATE TABLE allocation_targets (
    household_id   BIGINT       NOT NULL REFERENCES households (id),
    asset_class    VARCHAR(20)  NOT NULL,
    target_pct     NUMERIC(5, 2) NOT NULL CHECK (target_pct >= 0 AND target_pct <= 100),
    band_pct       NUMERIC(5, 2) NOT NULL DEFAULT 5 CHECK (band_pct >= 0 AND band_pct <= 50),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (household_id, asset_class)
);

-- Expense ratios (TER, % a year) a family entered for funds, from the fund house or AMFI.
CREATE TABLE fund_costs (
    household_id             BIGINT       NOT NULL REFERENCES households (id),
    instrument_id            BIGINT       NOT NULL REFERENCES instruments (id),
    expense_ratio_pct        NUMERIC(5, 3) NOT NULL CHECK (expense_ratio_pct >= 0 AND expense_ratio_pct <= 5),
    direct_expense_ratio_pct NUMERIC(5, 3) CHECK (direct_expense_ratio_pct >= 0 AND direct_expense_ratio_pct <= 5),
    updated_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (household_id, instrument_id)
);

-- Goals in today's money, with the inflation and return the family assumes.
CREATE TABLE goals (
    id                   BIGSERIAL PRIMARY KEY,
    household_id         BIGINT        NOT NULL REFERENCES households (id),
    name                 VARCHAR(150)  NOT NULL,
    target_amount        NUMERIC(18, 2) NOT NULL CHECK (target_amount > 0),
    target_date          DATE          NOT NULL,
    inflation_pct        NUMERIC(5, 2) NOT NULL DEFAULT 6,
    expected_return_pct  NUMERIC(5, 2) NOT NULL DEFAULT 10,
    notes                VARCHAR(500),
    created_by           BIGINT        REFERENCES users (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version              BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX ix_goals_household ON goals (household_id);
-- What is set aside for a goal: a holding, a net worth item or a SIP plan, with the share of it that counts.
CREATE TABLE goal_links (
    goal_id    BIGINT       NOT NULL REFERENCES goals (id) ON DELETE CASCADE,
    kind       VARCHAR(12)  NOT NULL CHECK (kind IN ('HOLDING', 'NET_WORTH', 'SIP')),
    ref_id     BIGINT       NOT NULL,
    share_pct  NUMERIC(5, 2) NOT NULL DEFAULT 100 CHECK (share_pct > 0 AND share_pct <= 100),
    PRIMARY KEY (goal_id, kind, ref_id)
);
