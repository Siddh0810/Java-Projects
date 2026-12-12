-- =====================================================================
-- V2 - Import-first foundation (Section 32). Tables exist from day one so
-- imported records can be traced to the ledger. Parsers/APIs arrive in Phase 3.
-- Imported transactions are posted through the same TransactionProcessingService.
-- =====================================================================

CREATE TABLE import_sources (
    code         VARCHAR(40) PRIMARY KEY,
    description  VARCHAR(200) NOT NULL,
    parser_class VARCHAR(200),
    enabled      BOOLEAN NOT NULL DEFAULT TRUE
);
INSERT INTO import_sources (code, description) VALUES
    ('CSV_TEMPLATE', 'Family Wealth CSV template'),
    ('EXCEL_TEMPLATE', 'Family Wealth Excel template'),
    ('CAS_CAMS_KFINTECH', 'Consolidated Account Statement (CAMS/KFintech)'),
    ('CAS_NSDL_CDSL', 'Depository CAS (NSDL/CDSL)'),
    ('BROKER_TRADEBOOK', 'Broker trade book'),
    ('BROKER_CONTRACT_NOTE', 'Broker contract note');

CREATE TABLE import_jobs (
    id              BIGSERIAL PRIMARY KEY,
    source_code     VARCHAR(40)  NOT NULL REFERENCES import_sources (code),
    status          VARCHAR(30)  NOT NULL,
    default_member_id  BIGINT REFERENCES family_members (id),
    default_account_id BIGINT REFERENCES investment_accounts (id),
    total_records   INT NOT NULL DEFAULT 0,
    valid_records   INT NOT NULL DEFAULT 0,
    imported_records INT NOT NULL DEFAULT 0,
    duplicate_records INT NOT NULL DEFAULT 0,
    failed_records  INT NOT NULL DEFAULT 0,
    warning_count   INT NOT NULL DEFAULT 0,
    error_summary   VARCHAR(2000),
    confirmed_by    BIGINT REFERENCES users (id),
    confirmed_at    TIMESTAMPTZ,
    created_by      BIGINT REFERENCES users (id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE import_files (
    id                BIGSERIAL PRIMARY KEY,
    import_job_id     BIGINT       NOT NULL REFERENCES import_jobs (id) ON DELETE CASCADE,
    original_filename VARCHAR(255) NOT NULL,
    content_type      VARCHAR(100) NOT NULL,
    size_bytes        BIGINT       NOT NULL,
    sha256            CHAR(64)     NOT NULL,
    storage_key       VARCHAR(500) NOT NULL,
    statement_id      VARCHAR(100),
    uploaded_by       BIGINT REFERENCES users (id),
    uploaded_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_import_files_sha ON import_files (sha256);

CREATE TABLE import_mappings (
    id             BIGSERIAL PRIMARY KEY,
    source_code    VARCHAR(40)  NOT NULL REFERENCES import_sources (code),
    mapping_type   VARCHAR(30)  NOT NULL,
    source_value   VARCHAR(250) NOT NULL,
    target_id      BIGINT,
    target_value   VARCHAR(250),
    created_by     BIGINT REFERENCES users (id),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (source_code, mapping_type, source_value)
);

CREATE TABLE import_records (
    id                BIGSERIAL PRIMARY KEY,
    import_job_id     BIGINT      NOT NULL REFERENCES import_jobs (id) ON DELETE CASCADE,
    row_number        INT         NOT NULL,
    raw_data          JSONB       NOT NULL,
    normalized_data   JSONB,
    status            VARCHAR(30) NOT NULL,
    ledger_transaction_id BIGINT REFERENCES ledger_transactions (id),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (import_job_id, row_number)
);

CREATE TABLE import_errors (
    id               BIGSERIAL PRIMARY KEY,
    import_record_id BIGINT       NOT NULL REFERENCES import_records (id) ON DELETE CASCADE,
    field_name       VARCHAR(60),
    error_code       VARCHAR(60)  NOT NULL,
    message          VARCHAR(500) NOT NULL
);

CREATE TABLE import_warnings (
    id               BIGSERIAL PRIMARY KEY,
    import_record_id BIGINT       NOT NULL REFERENCES import_records (id) ON DELETE CASCADE,
    field_name       VARCHAR(60),
    warning_code     VARCHAR(60)  NOT NULL,
    message          VARCHAR(500) NOT NULL
);

CREATE TABLE import_duplicate_candidates (
    id                    BIGSERIAL PRIMARY KEY,
    import_record_id      BIGINT       NOT NULL REFERENCES import_records (id) ON DELETE CASCADE,
    ledger_transaction_id BIGINT       NOT NULL REFERENCES ledger_transactions (id),
    match_type            VARCHAR(20)  NOT NULL,
    similarity_score      NUMERIC(5,4) NOT NULL,
    resolution            VARCHAR(20),
    resolved_by           BIGINT REFERENCES users (id),
    resolved_at           TIMESTAMPTZ
);

CREATE TABLE import_reconciliation_results (
    id                 BIGSERIAL PRIMARY KEY,
    import_job_id      BIGINT        NOT NULL REFERENCES import_jobs (id) ON DELETE CASCADE,
    family_member_id   BIGINT REFERENCES family_members (id),
    account_id         BIGINT REFERENCES investment_accounts (id),
    instrument_id      BIGINT REFERENCES instruments (id),
    statement_quantity NUMERIC(28,8),
    ledger_quantity    NUMERIC(28,8),
    difference         NUMERIC(28,8),
    statement_value    NUMERIC(24,4),
    status             VARCHAR(20)   NOT NULL,
    resolution_note    VARCHAR(500),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

ALTER TABLE ledger_transactions
    ADD CONSTRAINT fk_txn_import_record FOREIGN KEY (import_record_id) REFERENCES import_records (id);
