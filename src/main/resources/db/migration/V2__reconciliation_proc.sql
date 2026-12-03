-- CoreBridge Integration Hub — daily reconciliation
-- PL/pgSQL reconcile_daily_batch(p_target_date DATE)
--
-- Aggregates APPROVED transactions from integration_audit_log for p_target_date
-- (using the dedicated `amount` column added in V1 for clean & fast SUMs),
-- compares them against TRANSFERRED batches in mft_batch_transfers for the same date,
-- and UPSERTs the result (status MATCHED or DISCREPANCY) into daily_reconciliation_summary.

CREATE OR REPLACE FUNCTION reconcile_daily_batch(p_target_date DATE)
RETURNS VOID
LANGUAGE plpgsql
AS $$
DECLARE
    v_api_approved_count INT;
    v_api_total_amount   NUMERIC(18,2);
    v_mft_reported_count INT;
    v_mft_total_amount   NUMERIC(18,2);
    v_discrepancy_amount NUMERIC(18,2);
    v_status             VARCHAR(20);
BEGIN
    -- API side: APPROVED transactions for the target date
    SELECT
        COUNT(*),
        COALESCE(SUM(COALESCE(amount, 0)), 0)
      INTO
        v_api_approved_count,
        v_api_total_amount
      FROM integration_audit_log
     WHERE status = 'APPROVED'
       AND created_at::date = p_target_date;

    -- MFT side: TRANSFERRED batches for the target date
    SELECT
        COALESCE(SUM(record_count), 0),
        COALESCE(SUM(total_amount), 0)
      INTO
        v_mft_reported_count,
        v_mft_total_amount
      FROM mft_batch_transfers
     WHERE status = 'TRANSFERRED'
       AND created_at::date = p_target_date;

    v_discrepancy_amount := v_api_total_amount - v_mft_total_amount;

    IF v_api_approved_count = v_mft_reported_count
       AND v_discrepancy_amount = 0 THEN
        v_status := 'MATCHED';
    ELSE
        v_status := 'DISCREPANCY';
    END IF;

    INSERT INTO daily_reconciliation_summary (
        id,
        reconciliation_date,
        api_approved_count,
        api_total_amount,
        mft_reported_count,
        mft_total_amount,
        discrepancy_amount,
        status,
        executed_at
    ) VALUES (
        gen_random_uuid(),
        p_target_date,
        v_api_approved_count,
        v_api_total_amount,
        v_mft_reported_count,
        v_mft_total_amount,
        v_discrepancy_amount,
        v_status,
        NOW()
    )
    ON CONFLICT (reconciliation_date) DO UPDATE SET
        api_approved_count = EXCLUDED.api_approved_count,
        api_total_amount   = EXCLUDED.api_total_amount,
        mft_reported_count = EXCLUDED.mft_reported_count,
        mft_total_amount   = EXCLUDED.mft_total_amount,
        discrepancy_amount = EXCLUDED.discrepancy_amount,
        status             = EXCLUDED.status,
        executed_at        = EXCLUDED.executed_at;
END;
$$;
