-- =====================================================================
-- V18 - Two-step sign-in (authenticator app codes, RFC 6238).
--   * users: the authenticator secret (encrypted), when two-step was switched on,
--     and the last code step used (a code cannot be used twice).
--   * recovery codes: one-time codes for a lost phone, stored as hashes only.
--   * login challenges: after a correct password, a short-lived ticket that is
--     exchanged for a session only with a valid code.
--   * households: whether the family requires two-step sign-in for everyone.
-- =====================================================================
ALTER TABLE users ADD COLUMN totp_secret BYTEA;
ALTER TABLE users ADD COLUMN totp_enabled_at TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN totp_last_step BIGINT;

CREATE TABLE user_recovery_codes (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    code_hash   VARCHAR(64) NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_recovery_codes_user ON user_recovery_codes (user_id);

CREATE TABLE login_challenges (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ NOT NULL,
    attempts    INT         NOT NULL DEFAULT 0,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_challenges_user ON login_challenges (user_id);

ALTER TABLE households ADD COLUMN require_two_factor BOOLEAN NOT NULL DEFAULT false;
