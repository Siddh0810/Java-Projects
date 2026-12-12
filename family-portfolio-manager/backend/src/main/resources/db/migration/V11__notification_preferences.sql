-- =====================================================================
-- V11 - Notification centre (Phase 7): per-user preferences per type,
-- and delivery bookkeeping on notifications.
-- =====================================================================
CREATE TABLE notification_preferences (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id),
    type        VARCHAR(40)  NOT NULL,
    in_app      BOOLEAN      NOT NULL,
    email       BOOLEAN      NOT NULL,
    threshold   NUMERIC(10,4) CHECK (threshold > 0),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_notification_pref UNIQUE (user_id, type)
);

-- A notification row is kept even when in-app display is off (e.g. email only), so a check that runs
-- twice never notifies twice. Hidden rows are not shown in the inbox.
ALTER TABLE notifications ADD COLUMN hidden     BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE notifications ADD COLUMN emailed_at TIMESTAMPTZ;
CREATE INDEX ix_notifications_visible ON notifications (user_id, created_at DESC) WHERE hidden = FALSE;
