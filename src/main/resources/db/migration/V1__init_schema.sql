-- CoreBridge Integration Hub — initial schema
-- Tables: integration_audit_log, mft_batch_transfers, daily_reconciliation_summary

CREATE TABLE integration_audit_log (
    id                   UUID          PRIMARY KEY,
    correlation_id       VARCHAR(64)   NOT NULL,
    transaction_reference VARCHAR(64)  NOT NULL UNIQUE,
    source_system        VARCHAR(32)   NOT NULL,
    target_system        VARCHAR(32)   NOT NULL,
    operation_type       VARCHAR(64)   NOT NULL,
    status               VARCHAR(20)   NOT NULL,
    request_payload      TEXT,
    response_payload     TEXT,
    error_message        TEXT,
    -- Amount column added in V1 so daily reconciliation can aggregate cleanly & fast (see V2).
    amount               NUMERIC(18,2),
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_integration_audit_log_correlation_id
    ON integration_audit_log (correlation_id);
CREATE INDEX idx_integration_audit_log_status_created
    ON integration_audit_log (status, created_at);
CREATE INDEX idx_integration_audit_log_amount_approved
    ON integration_audit_log (created_at)
    WHERE status = 'APPROVED';

CREATE TABLE mft_batch_transfers (
    id               UUID          PRIMARY KEY,
    batch_id         VARCHAR(64)   NOT NULL UNIQUE,
    file_name        VARCHAR(255)  NOT NULL,
    sha256_checksum  VARCHAR(64)   NOT NULL,
    encrypted        BOOLEAN       NOT NULL DEFAULT TRUE,
    record_count     INT           NOT NULL,
    total_amount     NUMERIC(18,2) NOT NULL,
    status           VARCHAR(20)   NOT NULL,
    remote_path      VARCHAR(255),
    retry_count      INT           NOT NULL DEFAULT 0,
    error_details    TEXT,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_mft_batch_transfers_status_created
    ON mft_batch_transfers (status, created_at);

CREATE TABLE daily_reconciliation_summary (
    id                   UUID          PRIMARY KEY,
    reconciliation_date  DATE          NOT NULL UNIQUE,
    api_approved_count   INT           NOT NULL,
    api_total_amount     NUMERIC(18,2) NOT NULL,
    mft_reported_count   INT           NOT NULL,
    mft_total_amount     NUMERIC(18,2) NOT NULL,
    discrepancy_amount   NUMERIC(18,2) NOT NULL,
    status               VARCHAR(20)   NOT NULL,
    executed_at          TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
