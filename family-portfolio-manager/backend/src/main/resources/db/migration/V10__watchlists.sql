-- =====================================================================
-- V10 - Watchlists, price alerts (Phase 7) and in-app notifications.
-- Watchlists belong to a user. Alerts only notify; nothing is ever bought or sold.
-- =====================================================================
CREATE TABLE watchlists (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id),
    name        VARCHAR(100) NOT NULL,
    notes       VARCHAR(500),
    deleted_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uq_watchlist_name ON watchlists (user_id, lower(name)) WHERE deleted_at IS NULL;

CREATE TABLE watchlist_items (
    id            BIGSERIAL PRIMARY KEY,
    watchlist_id  BIGINT        NOT NULL REFERENCES watchlists (id) ON DELETE CASCADE,
    instrument_id BIGINT        NOT NULL REFERENCES instruments (id),
    notes         VARCHAR(500),
    added_on      DATE          NOT NULL,
    added_price   NUMERIC(20,6),            -- latest price when added, if there was one (never a guess)
    added_price_date DATE,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_watchlist_item UNIQUE (watchlist_id, instrument_id)
);
CREATE INDEX ix_watchlist_items_instrument ON watchlist_items (instrument_id);

CREATE TABLE price_alerts (
    id                      BIGSERIAL PRIMARY KEY,
    item_id                 BIGINT        NOT NULL REFERENCES watchlist_items (id) ON DELETE CASCADE,
    kind                    VARCHAR(20)   NOT NULL,   -- PRICE_ABOVE, PRICE_BELOW, DAY_MOVE_UP, DAY_MOVE_DOWN, DAY_MOVE
    threshold               NUMERIC(20,6) NOT NULL CHECK (threshold > 0),
    active                  BOOLEAN       NOT NULL DEFAULT TRUE,
    note                    VARCHAR(200),
    last_triggered_at       TIMESTAMPTZ,
    last_triggered_price    NUMERIC(20,6),
    last_triggered_price_date DATE,
    trigger_count           INT           NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version                 BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_alert_kind CHECK (kind IN ('PRICE_ABOVE', 'PRICE_BELOW', 'DAY_MOVE_UP', 'DAY_MOVE_DOWN', 'DAY_MOVE'))
);
CREATE INDEX ix_price_alerts_item ON price_alerts (item_id);

CREATE TABLE notifications (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id),
    type        VARCHAR(40)  NOT NULL,
    title       VARCHAR(200) NOT NULL,
    body        VARCHAR(1000),
    link        VARCHAR(300),
    dedupe_key  VARCHAR(200),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    read_at     TIMESTAMPTZ
);
CREATE INDEX ix_notifications_user ON notifications (user_id, created_at DESC);
CREATE UNIQUE INDEX uq_notification_dedupe ON notifications (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL;
