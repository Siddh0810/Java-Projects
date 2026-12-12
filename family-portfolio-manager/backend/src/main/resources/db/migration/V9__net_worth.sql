-- =====================================================================
-- V9 - Net worth (Phase 7): assets held outside the investment ledger
-- (deposits, property, gold, PPF/EPF/NPS, bank balances, insurance, crypto)
-- and liabilities (loans). Values are dated entries; history is kept.
-- =====================================================================
CREATE TABLE net_worth_items (
    id                 BIGSERIAL PRIMARY KEY,
    family_member_id   BIGINT        NOT NULL REFERENCES family_members (id),
    kind               VARCHAR(10)   NOT NULL,     -- ASSET, LIABILITY
    category           VARCHAR(30)   NOT NULL,
    name               VARCHAR(200)  NOT NULL,
    institution        VARCHAR(150),
    ownership_pct      NUMERIC(5,2)  NOT NULL DEFAULT 100 CHECK (ownership_pct > 0 AND ownership_pct <= 100),
    -- Deposit terms: when present the value is calculated from them instead of entered.
    principal          NUMERIC(20,4) CHECK (principal > 0),
    interest_rate_pct  NUMERIC(7,4)  CHECK (interest_rate_pct >= 0 AND interest_rate_pct <= 50),
    start_date         DATE,
    maturity_date      DATE,
    compounding        VARCHAR(20),                -- SIMPLE, MONTHLY, QUARTERLY, HALF_YEARLY, YEARLY
    emi                NUMERIC(20,4) CHECK (emi > 0),
    closed_on          DATE,
    notes              VARCHAR(500),
    created_by         BIGINT REFERENCES users (id),
    deleted_at         TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_nw_kind CHECK (kind IN ('ASSET', 'LIABILITY')),
    CONSTRAINT ck_nw_compounding CHECK (compounding IS NULL OR compounding IN ('SIMPLE', 'MONTHLY', 'QUARTERLY', 'HALF_YEARLY', 'YEARLY')),
    CONSTRAINT ck_nw_terms CHECK ((principal IS NULL AND interest_rate_pct IS NULL AND compounding IS NULL)
                                  OR (principal IS NOT NULL AND interest_rate_pct IS NOT NULL AND compounding IS NOT NULL AND start_date IS NOT NULL)),
    CONSTRAINT ck_nw_dates CHECK (maturity_date IS NULL OR start_date IS NULL OR maturity_date > start_date)
);
CREATE INDEX ix_nw_items_member ON net_worth_items (family_member_id) WHERE deleted_at IS NULL;

CREATE TABLE net_worth_values (
    id          BIGSERIAL PRIMARY KEY,
    item_id     BIGINT        NOT NULL REFERENCES net_worth_items (id),
    as_of       DATE          NOT NULL,
    amount      NUMERIC(20,4) NOT NULL CHECK (amount >= 0),
    source      VARCHAR(20)   NOT NULL,          -- MANUAL, STATEMENT
    note        VARCHAR(300),
    created_by  BIGINT REFERENCES users (id),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_nw_source CHECK (source IN ('MANUAL', 'STATEMENT')),
    CONSTRAINT uq_nw_value UNIQUE (item_id, as_of)
);
