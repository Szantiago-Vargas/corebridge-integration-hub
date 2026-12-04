-- CoreBridge Integration Hub — add correlation_id to MFT batch transfers (AGENTS.md rule 2).
-- Every SFTP transfer is persisted in mft_batch_transfers with its X-Correlation-ID.

ALTER TABLE mft_batch_transfers
    ADD COLUMN correlation_id VARCHAR(64);

CREATE INDEX idx_mft_batch_transfers_correlation_id
    ON mft_batch_transfers (correlation_id);
