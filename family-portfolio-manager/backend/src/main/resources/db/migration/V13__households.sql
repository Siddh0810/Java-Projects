-- =====================================================================
-- V13 - Households: several families on one installation, each private.
-- Family members, users, groups, import value mappings and audit entries
-- belong to a household; everything financial hangs off members or users,
-- so it is private to the household too. Instruments and market data stay
-- shared. Existing data becomes one household, "My Family".
-- =====================================================================
CREATE TABLE households (
    id                BIGSERIAL PRIMARY KEY,
    name              VARCHAR(100) NOT NULL,
    terms_accepted_at TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version           BIGINT       NOT NULL DEFAULT 0
);

-- One-time links that let a new family create its own household. Only a hash of the token is stored.
CREATE TABLE household_invites (
    id            BIGSERIAL PRIMARY KEY,
    token_hash    VARCHAR(64)  NOT NULL UNIQUE,
    note          VARCHAR(200),
    created_by    BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at    TIMESTAMPTZ  NOT NULL,
    used_at       TIMESTAMPTZ,
    household_id  BIGINT       REFERENCES households (id) ON DELETE SET NULL,
    revoked_at    TIMESTAMPTZ
);

-- Settings the platform administrator can change in the app (e.g. the sign-up mode).
CREATE TABLE platform_settings (
    key         VARCHAR(60)  PRIMARY KEY,
    value       VARCHAR(200) NOT NULL,
    updated_by  BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

INSERT INTO roles (code, description) VALUES
    ('PLATFORM_ADMIN', 'Runs the installation (market data, invites, health) without access to any family''s finances');
UPDATE roles SET description = 'Manages one family: members, accounts, users and settings of their household' WHERE code = 'ADMIN';

ALTER TABLE family_members  ADD COLUMN household_id BIGINT REFERENCES households (id);
ALTER TABLE users           ADD COLUMN household_id BIGINT REFERENCES households (id);
ALTER TABLE family_groups   ADD COLUMN household_id BIGINT REFERENCES households (id);
ALTER TABLE import_mappings ADD COLUMN household_id BIGINT REFERENCES households (id);
ALTER TABLE audit_logs      ADD COLUMN household_id BIGINT REFERENCES households (id) ON DELETE SET NULL;

-- Existing single-family data becomes one household.
DO $$
DECLARE hid BIGINT;
BEGIN
    IF EXISTS (SELECT 1 FROM users) OR EXISTS (SELECT 1 FROM family_members) THEN
        INSERT INTO households (name, terms_accepted_at) VALUES ('My Family', now()) RETURNING id INTO hid;
        UPDATE family_members  SET household_id = hid;
        UPDATE users           SET household_id = hid;
        UPDATE family_groups   SET household_id = hid;
        UPDATE import_mappings SET household_id = hid;
        UPDATE audit_logs      SET household_id = hid;
        -- The earliest administrator also runs the installation.
        INSERT INTO user_roles (user_id, role_code)
        SELECT u.id, 'PLATFORM_ADMIN' FROM users u JOIN user_roles r ON r.user_id = u.id AND r.role_code = 'ADMIN'
        ORDER BY u.id LIMIT 1
        ON CONFLICT DO NOTHING;
    END IF;
END $$;

ALTER TABLE family_members  ALTER COLUMN household_id SET NOT NULL;
ALTER TABLE users           ALTER COLUMN household_id SET NOT NULL;
ALTER TABLE family_groups   ALTER COLUMN household_id SET NOT NULL;
ALTER TABLE import_mappings ALTER COLUMN household_id SET NOT NULL;

CREATE INDEX ix_family_members_household ON family_members (household_id);
CREATE INDEX ix_users_household          ON users (household_id);
CREATE INDEX ix_family_groups_household  ON family_groups (household_id);
CREATE INDEX ix_audit_household          ON audit_logs (household_id, created_at DESC);

-- A value mapping ("RELIANCE-EQ" -> instrument 12, "ASHA" -> member 3) is private to the household.
ALTER TABLE import_mappings DROP CONSTRAINT IF EXISTS import_mappings_source_code_mapping_type_source_value_key;
ALTER TABLE import_mappings ADD CONSTRAINT uq_import_mapping UNIQUE (household_id, source_code, mapping_type, source_value);
