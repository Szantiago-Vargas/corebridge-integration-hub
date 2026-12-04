package com.corebridge.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Proyección de la vista {@code v_operational_reconciliation_report} (Flyway V4).
 *
 * <p>Une {@code daily_reconciliation_summary} con el conteo de lotes {@code TRANSFERRED} vs {@code
 * QUARANTINED} por fecha. Base para reportes CSV (Excel) y conexiones BI (Power BI).
 */
public interface OperationalReconciliationReport {

    LocalDate getReconciliationDate();

    int getApiApprovedCount();

    BigDecimal getApiTotalAmount();

    int getMftReportedCount();

    BigDecimal getMftTotalAmount();

    BigDecimal getDiscrepancyAmount();

    String getStatus();

    Instant getExecutedAt();

    int getTransferredCount();

    int getQuarantinedCount();

    BigDecimal getTransferredTotalAmount();

    BigDecimal getQuarantinedTotalAmount();
}
