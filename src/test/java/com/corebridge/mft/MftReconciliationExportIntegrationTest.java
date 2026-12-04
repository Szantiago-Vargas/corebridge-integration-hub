package com.corebridge.mft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.corebridge.domain.DailyReconciliationSummaryRepository;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditStatus;
import com.corebridge.domain.MftBatchTransfer;
import com.corebridge.domain.MftBatchTransferRepository;
import com.corebridge.domain.MftBatchTransferStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integración: vista V4 + export CSV UTF-8 con BOM en {@code GET
 * /api/v1/mft/reconciliation/export}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class MftReconciliationExportIntegrationTest {

    private static final String API_KEY = "dev-local-api-key";
    private static final LocalDate DATE = LocalDate.of(2024, 1, 15);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired private MockMvc mockMvc;
    @Autowired private IntegrationAuditLogRepository auditRepository;
    @Autowired private MftBatchTransferRepository mftRepository;
    @Autowired private DailyReconciliationSummaryRepository reconciliationRepository;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        r.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        r.add("spring.datasource.hikari.connection-init-sql", () -> "SET TIME ZONE 'UTC'");
        r.add("mft.scheduler.enabled", () -> "false");
    }

    @Test
    void exportsCsvWithBomAndOperationalColumns() throws Exception {
        // API approved.
        auditRepository.save(approved("rep-1", "100.00", DATE));
        auditRepository.save(approved("rep-2", "50.00", DATE));

        // One TRANSFERRED + one QUARANTINED batch on the same date.
        mftRepository.save(mft("batch-ok", MftBatchTransferStatus.TRANSFERRED, "150.00", 2, DATE));
        mftRepository.save(mft("batch-q", MftBatchTransferStatus.QUARANTINED, "10.00", 1, DATE));

        reconciliationRepository.reconcileDailyBatch(DATE);

        byte[] body =
                mockMvc.perform(
                                get("/api/v1/mft/reconciliation/export")
                                        .header("X-API-Key", API_KEY)
                                        .param("from", DATE.toString())
                                        .param("to", DATE.toString()))
                        .andExpect(status().isOk())
                        .andExpect(
                                header().string(
                                                "Content-Disposition",
                                                "attachment; filename=\"reconciliation-report.csv\""))
                        .andExpect(
                                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                        .content()
                                        .contentTypeCompatibleWith(
                                                MediaType.parseMediaType("text/csv")))
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray();

        // UTF-8 BOM EF BB BF for Excel.
        assertThat(body[0]).isEqualTo((byte) 0xEF);
        assertThat(body[1]).isEqualTo((byte) 0xBB);
        assertThat(body[2]).isEqualTo((byte) 0xBF);

        String csv = new String(body, 3, body.length - 3, StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertThat(lines[0])
                .isEqualTo(
                        "reconciliation_date,api_approved_count,api_total_amount,mft_reported_count,"
                                + "mft_total_amount,discrepancy_amount,status,executed_at,transferred_count,"
                                + "quarantined_count,transferred_total_amount,quarantined_total_amount");
        assertThat(lines).hasSizeGreaterThanOrEqualTo(2);

        String row = lines[1];
        assertThat(row).startsWith("2024-01-15,");
        // api approved=2 total=150; mft transferred=2 total=150; quarantined count=1 total=10.
        assertThat(row).contains(",2,150.00,2,150.00,0.00,");
        assertThat(row).contains(",MATCHED,");
        assertThat(row).endsWith(",1,1,150.00,10.00");
    }

    private static IntegrationAuditLog approved(String ref, String amount, LocalDate date) {
        IntegrationAuditLog log = new IntegrationAuditLog();
        log.setCorrelationId("corr-" + ref);
        log.setTransactionReference(ref);
        log.setSourceSystem("BIZAGI");
        log.setTargetSystem("BANTOTAL");
        log.setOperationType("EXECUTE_CORE_TRANSACTION");
        log.setStatus(IntegrationAuditStatus.APPROVED);
        log.setAmount(new BigDecimal(amount));
        log.setCreatedAt(date.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        return log;
    }

    private static MftBatchTransfer mft(
            String batchId,
            MftBatchTransferStatus status,
            String total,
            int count,
            LocalDate date) {
        MftBatchTransfer m = new MftBatchTransfer();
        m.setBatchId(batchId);
        m.setFileName(batchId + ".csv.pgp");
        m.setSha256Checksum("a".repeat(64));
        m.setEncrypted(true);
        m.setRecordCount(count);
        m.setTotalAmount(new BigDecimal(total));
        m.setStatus(status);
        m.setCreatedAt(date.atStartOfDay(ZoneOffset.UTC).toInstant());
        return m;
    }
}
