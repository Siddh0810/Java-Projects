-- =====================================================================
-- V16 - Lumpsum top-up rules. A user asks to be told when an index fund
-- (or index ETF) they follow has fallen more than a chosen percentage by
-- midday, judged from the index it tracks or an ETF that tracks the same
-- index. Signals only: nothing is ever bought automatically.
-- =====================================================================
CREATE TABLE topup_rules (
    id                       BIGSERIAL PRIMARY KEY,
    user_id                  BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    instrument_id            BIGINT       NOT NULL REFERENCES instruments (id),
    reference_kind           VARCHAR(10)  NOT NULL,          -- INDEX or ETF
    index_code               VARCHAR(30),                    -- when reference_kind = INDEX
    reference_instrument_id  BIGINT       REFERENCES instruments (id),   -- when reference_kind = ETF
    drop_pct                 NUMERIC(6, 2) NOT NULL,         -- 1.50 = alert when the day's change is -1.50 % or lower
    active                   BOOLEAN      NOT NULL DEFAULT TRUE,
    last_alerted_on          DATE,
    created_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version                  BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_topup_rule UNIQUE (user_id, instrument_id),
    CONSTRAINT ck_topup_reference CHECK ((reference_kind = 'INDEX' AND index_code IS NOT NULL AND reference_instrument_id IS NULL)
                                      OR (reference_kind = 'ETF' AND reference_instrument_id IS NOT NULL AND index_code IS NULL)),
    CONSTRAINT ck_topup_drop CHECK (drop_pct > 0 AND drop_pct <= 20)
);
CREATE INDEX ix_topup_rules_user ON topup_rules (user_id);
