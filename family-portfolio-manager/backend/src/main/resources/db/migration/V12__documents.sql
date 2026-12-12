-- =====================================================================
-- V12 - Documents (Phase 7). Files are stored encrypted (AES-256-GCM) under a
-- generated storage key; only metadata lives here. Deleting hides the document
-- and records who and why; the encrypted file is kept for the audit trail.
-- =====================================================================
CREATE TABLE documents (
    id                 BIGSERIAL PRIMARY KEY,
    family_member_id   BIGINT        NOT NULL REFERENCES family_members (id),
    account_id         BIGINT        REFERENCES investment_accounts (id),
    instrument_id      BIGINT        REFERENCES instruments (id),
    category           VARCHAR(30)   NOT NULL,
    title              VARCHAR(200)  NOT NULL,
    document_date      DATE,
    notes              VARCHAR(1000),
    original_filename  VARCHAR(255)  NOT NULL,
    file_type          VARCHAR(10)   NOT NULL,      -- PDF, XLSX, XLS, CSV (checked against the file's content)
    size_bytes         BIGINT        NOT NULL CHECK (size_bytes > 0),
    sha256             VARCHAR(64)   NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    storage_key        VARCHAR(100)  NOT NULL UNIQUE,
    key_version        INT           NOT NULL,
    uploaded_by        BIGINT        REFERENCES users (id),
    deleted_at         TIMESTAMPTZ,
    deleted_by         BIGINT        REFERENCES users (id),
    delete_reason      VARCHAR(500),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_document_category CHECK (category IN ('CONTRACT_NOTE', 'MF_STATEMENT', 'CAS', 'CAPITAL_GAINS', 'DIVIDEND',
                                                        'ACCOUNT_STATEMENT', 'TAX', 'OTHER')),
    CONSTRAINT ck_document_type CHECK (file_type IN ('PDF', 'XLSX', 'XLS', 'CSV'))
);
CREATE INDEX ix_documents_member ON documents (family_member_id, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX ix_documents_sha ON documents (sha256) WHERE deleted_at IS NULL;
