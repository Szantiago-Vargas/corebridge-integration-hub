package com.corebridge.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Entidad JPA mapeada a {@code daily_reconciliation_summary}; salida de {@code
 * reconcile_daily_batch}.
 */
@Entity
@Table(name = "daily_reconciliation_summary")
public class DailyReconciliationSummary {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "reconciliation_date", nullable = false, unique = true)
    private LocalDate reconciliationDate;

    @Column(name = "api_approved_count", nullable = false)
    private int apiApprovedCount;

    @Column(name = "api_total_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal apiTotalAmount;

    @Column(name = "mft_reported_count", nullable = false)
    private int mftReportedCount;

    @Column(name = "mft_total_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal mftTotalAmount;

    @Column(name = "discrepancy_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal discrepancyAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ReconciliationStatus status;

    @Column(name = "executed_at", nullable = false)
    private Instant executedAt;

    public DailyReconciliationSummary() {}

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public LocalDate getReconciliationDate() {
        return reconciliationDate;
    }

    public void setReconciliationDate(LocalDate reconciliationDate) {
        this.reconciliationDate = reconciliationDate;
    }

    public int getApiApprovedCount() {
        return apiApprovedCount;
    }

    public void setApiApprovedCount(int apiApprovedCount) {
        this.apiApprovedCount = apiApprovedCount;
    }

    public BigDecimal getApiTotalAmount() {
        return apiTotalAmount;
    }

    public void setApiTotalAmount(BigDecimal apiTotalAmount) {
        this.apiTotalAmount = apiTotalAmount;
    }

    public int getMftReportedCount() {
        return mftReportedCount;
    }

    public void setMftReportedCount(int mftReportedCount) {
        this.mftReportedCount = mftReportedCount;
    }

    public BigDecimal getMftTotalAmount() {
        return mftTotalAmount;
    }

    public void setMftTotalAmount(BigDecimal mftTotalAmount) {
        this.mftTotalAmount = mftTotalAmount;
    }

    public BigDecimal getDiscrepancyAmount() {
        return discrepancyAmount;
    }

    public void setDiscrepancyAmount(BigDecimal discrepancyAmount) {
        this.discrepancyAmount = discrepancyAmount;
    }

    public ReconciliationStatus getStatus() {
        return status;
    }

    public void setStatus(ReconciliationStatus status) {
        this.status = status;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }

    public void setExecutedAt(Instant executedAt) {
        this.executedAt = executedAt;
    }
}
