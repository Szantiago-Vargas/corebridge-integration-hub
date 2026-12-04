-- CoreBridge Integration Hub — operational reconciliation reporting view (Fase 4.1).
-- Joins daily_reconciliation_summary with per-date MFT batch counts (TRANSFERRED vs QUARANTINED).
-- Ready for Power BI / Excel / any JDBC/BI tool. Names kept in English per project convention.

CREATE OR REPLACE VIEW v_operational_reconciliation_report AS
SELECT
    d.reconciliation_date,
    d.api_approved_count,
    d.api_total_amount,
    d.mft_reported_count,
    d.mft_total_amount,
    d.discrepancy_amount,
    d.status,
    d.executed_at,
    COALESCE(m.transferred_count, 0)        AS transferred_count,
    COALESCE(m.quarantined_count, 0)        AS quarantined_count,
    COALESCE(m.transferred_total_amount, 0) AS transferred_total_amount,
    COALESCE(m.quarantined_total_amount, 0) AS quarantined_total_amount
FROM daily_reconciliation_summary d
LEFT JOIN (
    SELECT
        created_at::date AS batch_date,
        COUNT(*) FILTER (WHERE status = 'TRANSFERRED') AS transferred_count,
        COUNT(*) FILTER (WHERE status = 'QUARANTINED') AS quarantined_count,
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'TRANSFERRED'), 0) AS transferred_total_amount,
        COALESCE(SUM(total_amount) FILTER (WHERE status = 'QUARANTINED'), 0) AS quarantined_total_amount
    FROM mft_batch_transfers
    GROUP BY created_at::date
) m ON m.batch_date = d.reconciliation_date;
