package com.corebridge.mft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Tests unitarios de {@link BatchFileGeneratorService}. */
@ExtendWith(MockitoExtension.class)
class BatchFileGeneratorServiceTest {

    private static final LocalDate DATE = LocalDate.of(2024, 1, 15);
    private static final Instant AT =
            DATE.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600);

    @Mock private IntegrationAuditLogRepository auditLogRepository;

    @InjectMocks private BatchFileGeneratorService service;

    private static IntegrationAuditLog approved(String ref, String amount) {
        IntegrationAuditLog log = new IntegrationAuditLog();
        log.setCorrelationId("corr-" + ref);
        log.setTransactionReference(ref);
        log.setSourceSystem("BIZAGI");
        log.setTargetSystem("BANTOTAL");
        log.setOperationType("EXECUTE_CORE_TRANSACTION");
        log.setStatus(IntegrationAuditStatus.APPROVED);
        log.setAmount(new BigDecimal(amount));
        log.setCreatedAt(AT);
        return log;
    }

    @Test
    void generatesHeaderDetailAndControlWithTotalsAndSha256() {
        when(auditLogRepository.findByStatusAndCreatedAtRange(
                        eq(IntegrationAuditStatus.APPROVED), any(), any()))
                .thenReturn(List.of(approved("ref-1", "100.00"), approved("ref-2", "50.00")));

        BatchFile batch = service.generateBatch(DATE, "BATCH-1");

        assertThat(batch.batchId()).isEqualTo("BATCH-1");
        assertThat(batch.batchDate()).isEqualTo(DATE);
        assertThat(batch.fileName()).isEqualTo("batch-1.csv");
        assertThat(batch.recordCount()).isEqualTo(2);
        assertThat(batch.totalAmount()).isEqualByComparingTo("150.00");
        assertThat(batch.sha256Checksum()).hasSize(64);

        String csv = new String(batch.content(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\n");
        // Header + 2 detail + control.
        assertThat(lines).hasSize(4);
        assertThat(lines[0]).isEqualTo("H,BATCH-1,2024-01-15,2,150.00");
        assertThat(lines[1]).startsWith("D,ref-1,");
        assertThat(lines[2]).startsWith("D,ref-2,");
        assertThat(lines[1]).endsWith(",100.00," + AT);
        assertThat(lines[2]).endsWith(",50.00," + AT);
        assertThat(lines[3]).isEqualTo("C,2,150.00");

        // SHA-256 matches recomputation over the emitted bytes.
        assertThat(batch.sha256Checksum())
                .isEqualTo(BatchFileGeneratorService.sha256Hex(batch.content()));
    }

    @Test
    void emptyDayProducesZeroCountAndZeroTotal() {
        when(auditLogRepository.findByStatusAndCreatedAtRange(
                        eq(IntegrationAuditStatus.APPROVED), any(), any()))
                .thenReturn(List.of());

        BatchFile batch = service.generateBatch(DATE, "EMPTY");

        assertThat(batch.recordCount()).isZero();
        assertThat(batch.totalAmount()).isEqualByComparingTo("0.00");
        String csv = new String(batch.content(), StandardCharsets.UTF_8);
        assertThat(csv).contains("H,EMPTY,2024-01-15,0,0.00").contains("C,0,0.00");
    }

    @Test
    void sha256KnownVectors() {
        assertThat(BatchFileGeneratorService.sha256Hex(new byte[0]))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(BatchFileGeneratorService.sha256Hex("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void csvEscapesCommasQuotesAndNewlines() {
        assertThat(BatchFileGeneratorService.csv("a,b")).isEqualTo("\"a,b\"");
        assertThat(BatchFileGeneratorService.csv("a\"b")).isEqualTo("\"a\"\"b\"");
        assertThat(BatchFileGeneratorService.csv("a\nb")).isEqualTo("\"a\nb\"");
        assertThat(BatchFileGeneratorService.csv("plain")).isEqualTo("plain");
        assertThat(BatchFileGeneratorService.csv(null)).isEmpty();
    }
}
