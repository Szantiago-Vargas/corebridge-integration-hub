package com.corebridge.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Test de integración de repositorio contra Testcontainers PostgreSQL autocontenido (Flyway V1/V2
 * aplicado). Verifica mapeos JPA e invoca la función PL/pgSQL {@code reconcile_daily_batch}.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class DomainRepositoryIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET TIME ZONE 'UTC'");
    }

    @Autowired private IntegrationAuditLogRepository auditRepository;

    @Autowired private MftBatchTransferRepository mftRepository;

    @Autowired private DailyReconciliationSummaryRepository reconciliationRepository;

    @Autowired private TestEntityManager testEntityManager;

    @Test
    void integrationAuditLogMappingRoundTrip() {
        IntegrationAuditLog log =
                newAudit("ref-rt", IntegrationAuditStatus.APPROVED, new BigDecimal("123.45"), null);

        IntegrationAuditLog persisted = testEntityManager.persistAndFlush(log);
        testEntityManager.clear();

        Optional<IntegrationAuditLog> found = auditRepository.findByTransactionReference("ref-rt");
        assertThat(found).isPresent();
        IntegrationAuditLog loaded = found.get();
        assertThat(loaded.getId()).isNotNull();
        assertThat(loaded.getCorrelationId()).isEqualTo(persisted.getCorrelationId());
        assertThat(loaded.getTransactionReference()).isEqualTo("ref-rt");
        assertThat(loaded.getSourceSystem()).isEqualTo("BIZAGI");
        assertThat(loaded.getTargetSystem()).isEqualTo("BANTOTAL");
        assertThat(loaded.getOperationType()).isEqualTo("EXECUTE_CORE_TRANSACTION");
        assertThat(loaded.getStatus()).isEqualTo(IntegrationAuditStatus.APPROVED);
        assertThat(loaded.getAmount()).isEqualByComparingTo("123.45");
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
        assertThat(loaded.getRequestPayload()).isEqualTo("{}");
        assertThat(loaded.getResponsePayload()).isEqualTo("<ok/>");
    }

    @Test
    void filterByStatusAndDate() {
        LocalDate date = LocalDate.of(2024, 1, 15);
        Instant at = date.atStartOfDay(ZoneOffset.UTC).toInstant().plus(5, ChronoUnit.HOURS);
        testEntityManager.persistAndFlush(
                newAudit("ref-s1", IntegrationAuditStatus.APPROVED, BigDecimal.TEN, at));
        testEntityManager.persistAndFlush(
                newAudit("ref-s2", IntegrationAuditStatus.RECEIVED, BigDecimal.ONE, at));
        testEntityManager.persistAndFlush(
                newAudit(
                        "ref-s3",
                        IntegrationAuditStatus.APPROVED,
                        BigDecimal.TEN,
                        at.plus(1, ChronoUnit.DAYS)));
        testEntityManager.flush();

        Instant from = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = from.plus(1, ChronoUnit.DAYS);

        assertThat(auditRepository.findByStatus(IntegrationAuditStatus.APPROVED)).hasSize(2);
        assertThat(
                        auditRepository.findByStatusAndCreatedAtRange(
                                IntegrationAuditStatus.APPROVED, from, to))
                .hasSize(1);
        assertThat(
                        auditRepository.findByStatusAndCreatedAtRange(
                                IntegrationAuditStatus.RECEIVED, from, to))
                .hasSize(1);
        assertThat(
                        auditRepository.findByStatusAndCreatedAtBetween(
                                IntegrationAuditStatus.APPROVED, from, to))
                .hasSize(1);
    }

    @Test
    void mftBatchTransferMappingRoundTrip() {
        MftBatchTransfer mft = new MftBatchTransfer();
        mft.setBatchId("batch-" + UUID.randomUUID());
        mft.setFileName("batch.csv.pgp");
        mft.setSha256Checksum("a".repeat(64));
        mft.setEncrypted(true);
        mft.setRecordCount(1);
        mft.setTotalAmount(new BigDecimal("100.00"));
        mft.setStatus(MftBatchTransferStatus.TRANSFERRED);
        mft.setRemotePath("/upload/outbound");
        mft.setRetryCount(0);

        testEntityManager.persistAndFlush(mft);
        testEntityManager.clear();

        Optional<MftBatchTransfer> found = mftRepository.findByBatchId(mft.getBatchId());
        assertThat(found).isPresent();
        MftBatchTransfer loaded = found.get();
        assertThat(loaded.getId()).isNotNull();
        assertThat(loaded.getFileName()).isEqualTo("batch.csv.pgp");
        assertThat(loaded.getSha256Checksum()).hasSize(64);
        assertThat(loaded.isEncrypted()).isTrue();
        assertThat(loaded.getRecordCount()).isEqualTo(1);
        assertThat(loaded.getTotalAmount()).isEqualByComparingTo("100.00");
        assertThat(loaded.getStatus()).isEqualTo(MftBatchTransferStatus.TRANSFERRED);
        assertThat(loaded.getRemotePath()).isEqualTo("/upload/outbound");
        assertThat(loaded.getRetryCount()).isZero();
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(mftRepository.findByStatus(MftBatchTransferStatus.TRANSFERRED)).isNotEmpty();
    }

    @Test
    void reconcileDailyBatchMatched() {
        LocalDate date = LocalDate.of(2024, 1, 15);
        Instant at = date.atStartOfDay(ZoneOffset.UTC).toInstant().plus(10, ChronoUnit.HOURS);

        testEntityManager.persistAndFlush(
                newAudit(
                        "rec-approved-1",
                        IntegrationAuditStatus.APPROVED,
                        new BigDecimal("100.00"),
                        at));
        testEntityManager.persistAndFlush(
                newAudit(
                        "rec-approved-2",
                        IntegrationAuditStatus.APPROVED,
                        new BigDecimal("50.00"),
                        at));

        MftBatchTransfer mft = new MftBatchTransfer();
        mft.setBatchId("rec-batch-1");
        mft.setFileName("rec.csv.pgp");
        mft.setSha256Checksum("b".repeat(64));
        mft.setEncrypted(true);
        mft.setRecordCount(2);
        mft.setTotalAmount(new BigDecimal("150.00"));
        mft.setStatus(MftBatchTransferStatus.TRANSFERRED);
        mft.setCreatedAt(at);
        testEntityManager.persistAndFlush(mft);
        testEntityManager.flush();

        reconciliationRepository.reconcileDailyBatch(date);

        testEntityManager.flush();
        testEntityManager.clear();

        Optional<DailyReconciliationSummary> summary =
                reconciliationRepository.findByReconciliationDate(date);
        assertThat(summary).isPresent();
        DailyReconciliationSummary s = summary.get();
        assertThat(s.getReconciliationDate()).isEqualTo(date);
        assertThat(s.getApiApprovedCount()).isEqualTo(2);
        assertThat(s.getApiTotalAmount()).isEqualByComparingTo("150.00");
        assertThat(s.getMftReportedCount()).isEqualTo(2);
        assertThat(s.getMftTotalAmount()).isEqualByComparingTo("150.00");
        assertThat(s.getDiscrepancyAmount()).isEqualByComparingTo("0.00");
        assertThat(s.getStatus()).isEqualTo(ReconciliationStatus.MATCHED);
        assertThat(s.getExecutedAt()).isNotNull();

        // Idempotent re-run (upsert) does not duplicate rows.
        reconciliationRepository.reconcileDailyBatch(date);
        testEntityManager.flush();
        testEntityManager.clear();
        assertThat(reconciliationRepository.findByReconciliationDate(date)).isPresent();
    }

    @Test
    void reconcileDailyBatchDiscrepancy() {
        LocalDate date = LocalDate.of(2024, 1, 16);
        Instant at = date.atStartOfDay(ZoneOffset.UTC).toInstant().plus(1, ChronoUnit.HOURS);

        testEntityManager.persistAndFlush(
                newAudit("rec-d-1", IntegrationAuditStatus.APPROVED, new BigDecimal("100.00"), at));

        MftBatchTransfer mft = new MftBatchTransfer();
        mft.setBatchId("rec-batch-d");
        mft.setFileName("rec.csv.pgp");
        mft.setSha256Checksum("c".repeat(64));
        mft.setEncrypted(true);
        mft.setRecordCount(1);
        mft.setTotalAmount(new BigDecimal("90.00"));
        mft.setStatus(MftBatchTransferStatus.TRANSFERRED);
        mft.setCreatedAt(at);
        testEntityManager.persistAndFlush(mft);
        testEntityManager.flush();

        reconciliationRepository.reconcileDailyBatch(date);
        testEntityManager.flush();
        testEntityManager.clear();

        Optional<DailyReconciliationSummary> summary =
                reconciliationRepository.findByReconciliationDate(date);
        assertThat(summary).isPresent();
        assertThat(summary.get().getStatus()).isEqualTo(ReconciliationStatus.DISCREPANCY);
        assertThat(summary.get().getDiscrepancyAmount()).isEqualByComparingTo("10.00");
    }

    private static IntegrationAuditLog newAudit(
            String reference, IntegrationAuditStatus status, BigDecimal amount, Instant createdAt) {
        IntegrationAuditLog log = new IntegrationAuditLog();
        log.setCorrelationId("corr-" + reference);
        log.setTransactionReference(reference);
        log.setSourceSystem("BIZAGI");
        log.setTargetSystem("BANTOTAL");
        log.setOperationType("EXECUTE_CORE_TRANSACTION");
        log.setStatus(status);
        log.setAmount(amount);
        log.setRequestPayload("{}");
        log.setResponsePayload("<ok/>");
        if (createdAt != null) {
            log.setCreatedAt(createdAt);
        }
        return log;
    }
}
