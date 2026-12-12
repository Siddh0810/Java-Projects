-- =====================================================================
-- Family Wealth Manager - V1 core schema
-- Transaction-first: the ledger (ledger_transactions) is the source of truth.
-- holdings / acquisition_lots / lot_disposals are derived, rebuildable projections.
-- Money: NUMERIC(24,4). Quantities/units: NUMERIC(28,8). Prices/NAV: NUMERIC(24,8).
-- =====================================================================

-- ---------------------------------------------------------------------
-- Users & access
-- ---------------------------------------------------------------------
CREATE TABLE users (
    id              BIGSERIAL PRIMARY KEY,
    email           VARCHAR(254) NOT NULL,
    password_hash   VARCHAR(100) NOT NULL,
    full_name       VARCHAR(150) NOT NULL,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    linked_member_id BIGINT,
    failed_logins   INT          NOT NULL DEFAULT 0,
    locked_until    TIMESTAMPTZ,
    password_changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version         BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));

CREATE TABLE roles (
    code        VARCHAR(30) PRIMARY KEY,
    description VARCHAR(200) NOT NULL
);
INSERT INTO roles (code, description) VALUES
    ('ADMIN', 'Full access: manage family, investments, users and settings'),
    ('FAMILY_MEMBER', 'View permitted portfolios; edit only where explicitly permitted'),
    ('READ_ONLY', 'View permitted information only');

CREATE TABLE user_roles (
    user_id   BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role_code VARCHAR(30) NOT NULL REFERENCES roles (code),
    PRIMARY KEY (user_id, role_code)
);

CREATE TABLE refresh_tokens (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  CHAR(64)     NOT NULL UNIQUE,
    family_id   UUID         NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    revoked_at  TIMESTAMPTZ,
    replaced_by_hash CHAR(64),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    user_agent  VARCHAR(300),
    ip_address  VARCHAR(64)
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);

CREATE TABLE password_reset_tokens (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  CHAR(64)    NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE login_history (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT REFERENCES users (id) ON DELETE SET NULL,
    email       VARCHAR(254) NOT NULL,
    success     BOOLEAN      NOT NULL,
    reason      VARCHAR(100),
    ip_address  VARCHAR(64),
    user_agent  VARCHAR(300),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_history_user ON login_history (user_id, created_at DESC);

-- ---------------------------------------------------------------------
-- Family
-- ---------------------------------------------------------------------
CREATE TABLE family_members (
    id              BIGSERIAL PRIMARY KEY,
    full_name       VARCHAR(150) NOT NULL,
    relationship    VARCHAR(30)  NOT NULL,
    date_of_birth   DATE,
    email           VARCHAR(254),
    phone           VARCHAR(30),
    pan_last4       VARCHAR(4),
    photo_document_id BIGINT,
    notes           VARCHAR(2000),
    deleted_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT      NOT NULL DEFAULT 0
);

ALTER TABLE users ADD CONSTRAINT fk_users_linked_member FOREIGN KEY (linked_member_id) REFERENCES family_members (id);

CREATE TABLE family_member_permissions (
    id                BIGSERIAL PRIMARY KEY,
    user_id           BIGINT  NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    family_member_id  BIGINT  NOT NULL REFERENCES family_members (id) ON DELETE CASCADE,
    can_view          BOOLEAN NOT NULL DEFAULT TRUE,
    can_edit          BOOLEAN NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, family_member_id)
);

CREATE TABLE family_groups (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    created_by  BIGINT REFERENCES users (id),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    version     BIGINT      NOT NULL DEFAULT 0
);

CREATE TABLE family_group_members (
    group_id   BIGINT NOT NULL REFERENCES family_groups (id) ON DELETE CASCADE,
    member_id  BIGINT NOT NULL REFERENCES family_members (id) ON DELETE CASCADE,
    PRIMARY KEY (group_id, member_id)
);

-- ---------------------------------------------------------------------
-- Investment accounts (demat, MF folio, bank, international brokerage...)
-- ---------------------------------------------------------------------
CREATE TABLE investment_accounts (
    id                BIGSERIAL PRIMARY KEY,
    name              VARCHAR(150) NOT NULL,
    account_type      VARCHAR(30)  NOT NULL,
    institution       VARCHAR(150),
    account_ref_masked VARCHAR(40),
    folio_number      VARCHAR(40),
    base_currency     CHAR(3)      NOT NULL DEFAULT 'INR',
    holding_mode      VARCHAR(20)  NOT NULL DEFAULT 'SINGLE',
    cost_basis_method VARCHAR(20)  NOT NULL DEFAULT 'FIFO',
    opened_on         DATE,
    closed_on         DATE,
    notes             VARCHAR(2000),
    deleted_at        TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    version           BIGINT      NOT NULL DEFAULT 0
);

-- Legal ownership of an account. Holdings/transactions also carry the owning
-- family member, which must be one of the account's members.
CREATE TABLE account_members (
    account_id        BIGINT      NOT NULL REFERENCES investment_accounts (id) ON DELETE CASCADE,
    family_member_id  BIGINT      NOT NULL REFERENCES family_members (id),
    ownership_role    VARCHAR(20) NOT NULL DEFAULT 'PRIMARY',
    PRIMARY KEY (account_id, family_member_id)
);
CREATE INDEX ix_account_members_member ON account_members (family_member_id);

-- ---------------------------------------------------------------------
-- Instruments (stocks, ETFs, mutual fund schemes, bonds, gold, ...)
-- ---------------------------------------------------------------------
CREATE TABLE instruments (
    id              BIGSERIAL PRIMARY KEY,
    asset_type      VARCHAR(30)  NOT NULL,
    name            VARCHAR(250) NOT NULL,
    symbol          VARCHAR(40),
    exchange        VARCHAR(20),
    isin            VARCHAR(12),
    scheme_code     VARCHAR(20),
    amc             VARCHAR(150),
    fund_category   VARCHAR(40),
    plan_type       VARCHAR(10),
    option_type     VARCHAR(20),
    sector          VARCHAR(100),
    market_cap_bucket VARCHAR(20),
    currency        CHAR(3)      NOT NULL DEFAULT 'INR',
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version         BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_instruments_symbol_exchange ON instruments (upper(symbol), upper(exchange)) WHERE symbol IS NOT NULL AND exchange IS NOT NULL;
CREATE UNIQUE INDEX ux_instruments_scheme_code ON instruments (scheme_code) WHERE scheme_code IS NOT NULL;
CREATE INDEX ix_instruments_isin ON instruments (isin);
CREATE INDEX ix_instruments_name ON instruments (lower(name));

-- ---------------------------------------------------------------------
-- Central transaction ledger (source of truth)
-- Rows are never updated in place for financial fields: a correction marks
-- the original SUPERSEDED and inserts a new ACTIVE row (supersedes_id).
-- A deletion marks the row REVERSED.
-- ---------------------------------------------------------------------
CREATE TABLE ledger_transactions (
    id                  BIGSERIAL PRIMARY KEY,
    family_member_id    BIGINT       NOT NULL REFERENCES family_members (id),
    account_id          BIGINT       NOT NULL REFERENCES investment_accounts (id),
    instrument_id       BIGINT       REFERENCES instruments (id),
    asset_type          VARCHAR(30),
    txn_type            VARCHAR(30)  NOT NULL,
    leg                 VARCHAR(3),
    trade_date          DATE         NOT NULL,
    settlement_date     DATE,
    quantity            NUMERIC(28,8),
    price               NUMERIC(24,8),
    gross_amount        NUMERIC(24,4) NOT NULL DEFAULT 0,
    charges             NUMERIC(24,4) NOT NULL DEFAULT 0,
    taxes               NUMERIC(24,4) NOT NULL DEFAULT 0,
    net_amount          NUMERIC(24,4) NOT NULL DEFAULT 0,
    currency            CHAR(3)       NOT NULL DEFAULT 'INR',
    fx_rate             NUMERIC(20,10) NOT NULL DEFAULT 1,
    ratio_from          NUMERIC(20,8),
    ratio_to            NUMERIC(20,8),
    cost_apportion_pct  NUMERIC(12,10),
    linked_transaction_id BIGINT     REFERENCES ledger_transactions (id),
    source              VARCHAR(20)  NOT NULL DEFAULT 'MANUAL',
    external_reference  VARCHAR(100),
    idempotency_key     VARCHAR(100),
    import_record_id    BIGINT,
    notes               VARCHAR(2000),
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    supersedes_id       BIGINT       REFERENCES ledger_transactions (id),
    status_reason       VARCHAR(500),
    created_by          BIGINT       REFERENCES users (id),
    updated_by          BIGINT       REFERENCES users (id),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_txn_status CHECK (status IN ('ACTIVE', 'SUPERSEDED', 'REVERSED')),
    CONSTRAINT ck_txn_leg CHECK (leg IS NULL OR leg IN ('IN', 'OUT')),
    CONSTRAINT ck_txn_amounts CHECK (charges >= 0 AND taxes >= 0 AND fx_rate > 0)
);
CREATE INDEX ix_txn_position ON ledger_transactions (family_member_id, account_id, instrument_id, trade_date) WHERE status = 'ACTIVE';
CREATE INDEX ix_txn_member_date ON ledger_transactions (family_member_id, trade_date DESC);
CREATE INDEX ix_txn_account ON ledger_transactions (account_id);
CREATE INDEX ix_txn_instrument ON ledger_transactions (instrument_id);
CREATE INDEX ix_txn_linked ON ledger_transactions (linked_transaction_id) WHERE linked_transaction_id IS NOT NULL;
CREATE UNIQUE INDEX ux_txn_idempotency ON ledger_transactions (idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE UNIQUE INDEX ux_txn_external_ref ON ledger_transactions (account_id, source, external_reference)
    WHERE external_reference IS NOT NULL AND status = 'ACTIVE';

-- ---------------------------------------------------------------------
-- Derived projections (rebuildable from the ledger)
-- ---------------------------------------------------------------------
CREATE TABLE holdings (
    id                  BIGSERIAL PRIMARY KEY,
    family_member_id    BIGINT        NOT NULL REFERENCES family_members (id),
    account_id          BIGINT        NOT NULL REFERENCES investment_accounts (id),
    instrument_id       BIGINT        NOT NULL REFERENCES instruments (id),
    quantity            NUMERIC(28,8) NOT NULL,
    cost_basis          NUMERIC(24,4) NOT NULL,
    cost_basis_base     NUMERIC(24,4) NOT NULL,
    average_cost        NUMERIC(24,8),
    realized_pnl        NUMERIC(24,4) NOT NULL DEFAULT 0,
    realized_pnl_base   NUMERIC(24,4) NOT NULL DEFAULT 0,
    income              NUMERIC(24,4) NOT NULL DEFAULT 0,
    income_base         NUMERIC(24,4) NOT NULL DEFAULT 0,
    taxes_withheld_base NUMERIC(24,4) NOT NULL DEFAULT 0,
    expensed_charges_base NUMERIC(24,4) NOT NULL DEFAULT 0,
    total_invested_base NUMERIC(24,4) NOT NULL DEFAULT 0,
    first_acquired_on   DATE,
    last_transaction_on DATE,
    transaction_count   INT           NOT NULL DEFAULT 0,
    rebuilt_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (family_member_id, account_id, instrument_id)
);
CREATE INDEX ix_holdings_member ON holdings (family_member_id);

CREATE TABLE acquisition_lots (
    id                  BIGSERIAL PRIMARY KEY,
    holding_id          BIGINT        NOT NULL REFERENCES holdings (id) ON DELETE CASCADE,
    source_transaction_id BIGINT      NOT NULL REFERENCES ledger_transactions (id),
    lot_sequence        INT           NOT NULL,
    acquired_on         DATE          NOT NULL,
    original_quantity   NUMERIC(28,8) NOT NULL,
    remaining_quantity  NUMERIC(28,8) NOT NULL,
    original_cost       NUMERIC(24,4) NOT NULL,
    remaining_cost      NUMERIC(24,4) NOT NULL,
    remaining_cost_base NUMERIC(24,4) NOT NULL,
    origin              VARCHAR(30)   NOT NULL,
    UNIQUE (holding_id, lot_sequence)
);

CREATE TABLE lot_disposals (
    id                  BIGSERIAL PRIMARY KEY,
    holding_id          BIGINT        NOT NULL REFERENCES holdings (id) ON DELETE CASCADE,
    lot_id              BIGINT        NOT NULL REFERENCES acquisition_lots (id) ON DELETE CASCADE,
    disposal_transaction_id BIGINT    NOT NULL REFERENCES ledger_transactions (id),
    acquired_on         DATE          NOT NULL,
    disposed_on         DATE          NOT NULL,
    quantity            NUMERIC(28,8) NOT NULL,
    cost                NUMERIC(24,4) NOT NULL,
    proceeds            NUMERIC(24,4) NOT NULL,
    realized_pnl        NUMERIC(24,4) NOT NULL,
    cost_base           NUMERIC(24,4) NOT NULL,
    proceeds_base       NUMERIC(24,4) NOT NULL,
    realized_pnl_base   NUMERIC(24,4) NOT NULL,
    holding_period_days INT           NOT NULL
);
CREATE INDEX ix_disposals_date ON lot_disposals (disposed_on);

-- ---------------------------------------------------------------------
-- Normalized market prices (provider-independent). Phase 4 adds provider
-- adapters that write here; Phase 2 supports manual valuations.
-- ---------------------------------------------------------------------
CREATE TABLE market_prices (
    id              BIGSERIAL PRIMARY KEY,
    instrument_id   BIGINT        NOT NULL REFERENCES instruments (id),
    price_date      DATE          NOT NULL,
    price           NUMERIC(24,8) NOT NULL CHECK (price > 0),
    currency        CHAR(3)       NOT NULL,
    price_type      VARCHAR(20)   NOT NULL,
    quality_status  VARCHAR(20)   NOT NULL,
    provider        VARCHAR(50)   NOT NULL,
    market_timestamp TIMESTAMPTZ,
    fetched_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    entered_by      BIGINT REFERENCES users (id),
    UNIQUE (instrument_id, price_date, provider)
);
CREATE INDEX ix_market_prices_latest ON market_prices (instrument_id, price_date DESC);

CREATE TABLE fx_rates (
    id              BIGSERIAL PRIMARY KEY,
    from_currency   CHAR(3)        NOT NULL,
    to_currency     CHAR(3)        NOT NULL,
    rate_date       DATE           NOT NULL,
    rate            NUMERIC(20,10) NOT NULL CHECK (rate > 0),
    provider        VARCHAR(50)    NOT NULL,
    fetched_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    UNIQUE (from_currency, to_currency, rate_date, provider)
);

-- ---------------------------------------------------------------------
-- Audit
-- ---------------------------------------------------------------------
CREATE TABLE audit_logs (
    id           BIGSERIAL PRIMARY KEY,
    entity_type  VARCHAR(60)  NOT NULL,
    entity_id    VARCHAR(60)  NOT NULL,
    action       VARCHAR(40)  NOT NULL,
    before_state JSONB,
    after_state  JSONB,
    reason       VARCHAR(500),
    user_id      BIGINT REFERENCES users (id),
    ip_address   VARCHAR(64),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX ix_audit_created ON audit_logs (created_at DESC);
