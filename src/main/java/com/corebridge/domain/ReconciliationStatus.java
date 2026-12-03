package com.corebridge.domain;

/**
 * Estado resultado de una fila {@link DailyReconciliationSummary} producida por {@code
 * reconcile_daily_batch}.
 */
public enum ReconciliationStatus {
    /** Totales aprobados por API coinciden con totales transferidos por MFT. */
    MATCHED,
    /** Totales aprobados por API divergen de totales transferidos por MFT. */
    DISCREPANCY
}
