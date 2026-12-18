-- =====================================================================
-- V19 - Family emergency file: what the family needs if something happens to someone.
--   * nominations: who is nominated on each account or asset, and their share.
--   * emergency contacts: CA, lawyer, insurance agent, trusted people.
--   * emergency info: where the will, documents and locker are, and instructions.
--     These notes are stored encrypted (the same key as documents).
-- Family administrators only.
-- =====================================================================
CREATE TABLE nominations (
    id            BIGSERIAL PRIMARY KEY,
    household_id  BIGINT        NOT NULL REFERENCES households (id),
    subject_kind  VARCHAR(12)   NOT NULL CHECK (subject_kind IN ('ACCOUNT', 'NET_WORTH')),
    subject_id    BIGINT        NOT NULL,
    nominee_name  VARCHAR(150)  NOT NULL,
    relationship  VARCHAR(40),
    share_pct     NUMERIC(5, 2) NOT NULL CHECK (share_pct > 0 AND share_pct <= 100),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_nominations_subject ON nominations (household_id, subject_kind, subject_id);

CREATE TABLE emergency_contacts (
    id            BIGSERIAL PRIMARY KEY,
    household_id  BIGINT        NOT NULL REFERENCES households (id),
    name          VARCHAR(150)  NOT NULL,
    role          VARCHAR(60)   NOT NULL,
    phone         VARCHAR(40),
    email         VARCHAR(200),
    notes         VARCHAR(500),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_emergency_contacts_household ON emergency_contacts (household_id);

CREATE TABLE emergency_info (
    household_id  BIGINT        PRIMARY KEY REFERENCES households (id),
    sealed        BYTEA         NOT NULL,
    updated_by    BIGINT        REFERENCES users (id) ON DELETE SET NULL,
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
