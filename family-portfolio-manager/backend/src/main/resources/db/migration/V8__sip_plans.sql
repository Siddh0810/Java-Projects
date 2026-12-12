-- =====================================================================
-- V8 - SIP plans (Phase 7). A plan records an intended recurring purchase;
-- the app never places orders. Instalments are matched to ledger purchases.
-- =====================================================================
CREATE TABLE sip_plans (
    id                BIGSERIAL PRIMARY KEY,
    family_member_id  BIGINT        NOT NULL REFERENCES family_members (id),
    account_id        BIGINT        NOT NULL REFERENCES investment_accounts (id),
    instrument_id     BIGINT        NOT NULL REFERENCES instruments (id),
    amount            NUMERIC(20,4) NOT NULL CHECK (amount > 0),
    frequency         VARCHAR(20)   NOT NULL,     -- MONTHLY, QUARTERLY, WEEKLY
    day_of_month      INT CHECK (day_of_month BETWEEN 1 AND 28),
    day_of_week       INT CHECK (day_of_week BETWEEN 1 AND 7),
    start_date        DATE          NOT NULL,
    end_date          DATE,
    step_up_pct       NUMERIC(6,2) CHECK (step_up_pct >= 0 AND step_up_pct <= 100),
    status            VARCHAR(20)   NOT NULL,     -- ACTIVE, PAUSED, STOPPED
    notes             VARCHAR(500),
    created_by        BIGINT REFERENCES users (id),
    deleted_at        TIMESTAMPTZ,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version           BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_sip_frequency CHECK (frequency IN ('MONTHLY', 'QUARTERLY', 'WEEKLY')),
    CONSTRAINT ck_sip_status CHECK (status IN ('ACTIVE', 'PAUSED', 'STOPPED')),
    CONSTRAINT ck_sip_dates CHECK (end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX ix_sip_member ON sip_plans (family_member_id) WHERE deleted_at IS NULL;

-- Pause history: instalments due inside a pause are "skipped", not "missed".
CREATE TABLE sip_pauses (
    id          BIGSERIAL PRIMARY KEY,
    sip_plan_id BIGINT NOT NULL REFERENCES sip_plans (id) ON DELETE CASCADE,
    from_date   DATE   NOT NULL,
    until_date  DATE,
    CONSTRAINT ck_sip_pause_dates CHECK (until_date IS NULL OR until_date >= from_date)
);
CREATE INDEX ix_sip_pauses_plan ON sip_pauses (sip_plan_id);
