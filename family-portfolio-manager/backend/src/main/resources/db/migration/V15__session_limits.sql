-- =====================================================================
-- V15 - Session limits. Every refresh token remembers when its sign-in
-- began, so a session can end after SESSION_MAX_AGE however active it is,
-- and after SESSION_IDLE_TIMEOUT without activity. Existing sessions count
-- from the moment their current token was issued.
-- =====================================================================
ALTER TABLE refresh_tokens ADD COLUMN session_started_at TIMESTAMPTZ;
UPDATE refresh_tokens SET session_started_at = created_at;
ALTER TABLE refresh_tokens ALTER COLUMN session_started_at SET NOT NULL;
ALTER TABLE refresh_tokens ALTER COLUMN session_started_at SET DEFAULT now();
