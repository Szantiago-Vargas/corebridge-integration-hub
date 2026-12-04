package com.corebridge.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA de {@link DailyReconciliationSummary}. */
@Repository
public interface DailyReconciliationSummaryRepository
        extends JpaRepository<DailyReconciliationSummary, UUID>,
                DailyReconciliationSummaryRepositoryCustom {

    Optional<DailyReconciliationSummary> findByReconciliationDate(LocalDate reconciliationDate);

    /**
     * Reporte operativo desde la vista {@code v_operational_reconciliation_report} (V4):
     * conciliación diaria + lotes {@code TRANSFERRED} vs {@code QUARANTINED} por fecha, rango
     * inclusivo.
     */
    @Query(
            nativeQuery = true,
            value =
                    "SELECT reconciliation_date AS reconciliationDate, "
                            + "api_approved_count AS apiApprovedCount, api_total_amount AS apiTotalAmount, "
                            + "mft_reported_count AS mftReportedCount, mft_total_amount AS mftTotalAmount, "
                            + "discrepancy_amount AS discrepancyAmount, status AS status, executed_at AS executedAt, "
                            + "transferred_count AS transferredCount, quarantined_count AS quarantinedCount, "
                            + "transferred_total_amount AS transferredTotalAmount, quarantined_total_amount AS quarantinedTotalAmount "
                            + "FROM v_operational_reconciliation_report "
                            + "WHERE reconciliation_date >= :from AND reconciliation_date <= :to "
                            + "ORDER BY reconciliation_date ASC")
    List<OperationalReconciliationReport> findOperationalReport(
            @Param("from") LocalDate from, @Param("to") LocalDate to);
}
