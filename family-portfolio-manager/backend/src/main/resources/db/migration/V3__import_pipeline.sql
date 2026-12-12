-- =====================================================================
-- V3 - Import pipeline (Phase 3): staging metadata, holdings-statement
-- reconciliation and duplicate resolution tracking.
-- =====================================================================

INSERT INTO import_sources (code, description) VALUES
    ('HOLDINGS_STATEMENT', 'Holdings statement (reconciliation only, never changes the ledger)');

-- Formats that need sample statements before a parser can be trusted are listed but disabled.
UPDATE import_sources SET enabled = FALSE
 WHERE code IN ('CAS_CAMS_KFINTECH', 'CAS_NSDL_CDSL', 'BROKER_CONTRACT_NOTE');

ALTER TABLE import_jobs
    ADD COLUMN job_kind     VARCHAR(20)  NOT NULL DEFAULT 'TRANSACTIONS',
    ADD COLUMN preset       VARCHAR(40)  NOT NULL DEFAULT 'TEMPLATE',
    ADD COLUMN file_format  VARCHAR(10),
    ADD COLUMN options      JSONB,
    ADD COLUMN headers      JSONB,
    ADD COLUMN column_mapping JSONB,
    ADD COLUMN notices      JSONB,
    ADD COLUMN statement_date DATE,
    ADD COLUMN completed_at TIMESTAMPTZ;
ALTER TABLE import_jobs ADD CONSTRAINT ck_import_job_kind CHECK (job_kind IN ('TRANSACTIONS', 'HOLDINGS'));
CREATE INDEX ix_import_jobs_created_by ON import_jobs (created_by, created_at DESC);

ALTER TABLE import_records
    ADD COLUMN family_member_id BIGINT REFERENCES family_members (id),
    ADD COLUMN account_id       BIGINT REFERENCES investment_accounts (id),
    ADD COLUMN instrument_id    BIGINT REFERENCES instruments (id),
    ADD COLUMN trade_date       DATE,
    ADD COLUMN user_decision    VARCHAR(20);
CREATE INDEX ix_import_records_job_status ON import_records (import_job_id, status);
CREATE INDEX ix_ledger_import_record ON ledger_transactions (import_record_id) WHERE import_record_id IS NOT NULL;
CREATE INDEX ix_ledger_account_extref ON ledger_transactions (account_id, external_reference)
    WHERE external_reference IS NOT NULL AND status = 'ACTIVE';

ALTER TABLE import_reconciliation_results
    ADD COLUMN row_number       INT,
    ADD COLUMN instrument_label VARCHAR(250),
    ADD COLUMN statement_avg_cost NUMERIC(24,8),
    ADD COLUMN ledger_avg_cost  NUMERIC(24,8),
    ADD COLUMN resolved_by      BIGINT REFERENCES users (id),
    ADD COLUMN resolved_at      TIMESTAMPTZ;
CREATE INDEX ix_import_recon_job ON import_reconciliation_results (import_job_id);
