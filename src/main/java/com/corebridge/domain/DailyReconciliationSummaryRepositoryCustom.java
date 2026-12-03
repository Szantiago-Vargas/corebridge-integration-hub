package com.corebridge.domain;

import java.time.LocalDate;

/** Fragmento custom Spring Data JPA para invocar procedimientos/funciones PL/pgSQL. */
public interface DailyReconciliationSummaryRepositoryCustom {

    /**
     * Invoca la función PL/pgSQL {@code reconcile_daily_batch(p_target_date DATE)} que agrega
     * transacciones {@code APPROVED} de {@code integration_audit_log} vs batches {@code
     * TRANSFERRED} en {@code mft_batch_transfers} para {@code targetDate} y hace upsert de una fila
     * {@code MATCHED}/{@code DISCREPANCY} en {@code daily_reconciliation_summary}.
     */
    void reconcileDailyBatch(LocalDate targetDate);
}
