package com.corebridge.mft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.corebridge.domain.DailyReconciliationSummary;
import com.corebridge.domain.DailyReconciliationSummaryRepository;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditStatus;
import com.corebridge.domain.MftBatchTransfer;
import com.corebridge.domain.MftBatchTransferRepository;
import com.corebridge.domain.MftBatchTransferStatus;
import com.corebridge.domain.ReconciliationStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.auth.password.AcceptAllPasswordAuthenticator;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end MFT: Testcontainers PostgreSQL + servidor SFTP embebido Apache MINA SSHD.
 *
 * <p>Escenario exitoso: transacciones {@code APPROVED} -> POST {@code /api/v1/mft/batches/execute}
 * -> archivo {@code .csv.pgp} en {@code /upload/outbound}, descifrable, {@code TRANSFERRED}, y
 * conciliación {@code MATCHED}. Escenario de cuarentena: error de envío SFTP -> {@code QUARANTINED}
 * auditado sin fallos silenciosos (sin conciliar).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MftPipelineIntegrationTest {

    private static final String API_KEY = "dev-local-api-key";
    private static final String SFTP_USER = "corebridge";
    private static final String SFTP_PASSWORD = "corebridge";
    private static final LocalDate DATE = LocalDate.of(2024, 1, 15);
    private static final LocalDate DATE_Q = LocalDate.of(2024, 1, 16);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static SshServer sshServer;
    static Path sftpRoot;

    @Autowired private MockMvc mockMvc;
    @Autowired private IntegrationAuditLogRepository auditRepository;
    @Autowired private MftBatchTransferRepository mftRepository;
    @Autowired private DailyReconciliationSummaryRepository reconciliationRepository;
    @Autowired private PgpEncryptionService pgpEncryptionService;

    @BeforeAll
    static void startEmbeddedSftp(@TempDir Path tempDir) throws Exception {
        sftpRoot = tempDir.resolve("sftp");
        Files.createDirectories(sftpRoot.resolve("upload/outbound"));
        Files.createDirectories(sftpRoot.resolve("upload/quarantine"));

        sshServer = SshServer.setUpDefaultServer();
        sshServer.setPort(0); // random free port
        sshServer.setKeyPairProvider(
                new SimpleGeneratorHostKeyProvider(tempDir.resolve("hostkey.ser")));
        sshServer.setPasswordAuthenticator(AcceptAllPasswordAuthenticator.INSTANCE);
        sshServer.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        sshServer.setFileSystemFactory(new VirtualFileSystemFactory(sftpRoot));
        sshServer.start();
    }

    @AfterAll
    static void stopEmbeddedSftp() throws Exception {
        if (sshServer != null && sshServer.isStarted()) {
            sshServer.stop();
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        r.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        r.add("spring.datasource.hikari.connection-init-sql", () -> "SET TIME ZONE 'UTC'");
        r.add("mft.sftp.host", () -> "localhost");
        r.add("mft.sftp.port", () -> String.valueOf(sshServer.getPort()));
        r.add("mft.sftp.username", () -> SFTP_USER);
        r.add("mft.sftp.password", () -> SFTP_PASSWORD);
        r.add("mft.sftp.remote-outbound", () -> "/upload/outbound");
        r.add("mft.sftp.remote-quarantine", () -> "/upload/quarantine");
        r.add("mft.sftp.connect-timeout-ms", () -> "15000");
        r.add("mft.sftp.max-retries", () -> "3");
        r.add("mft.sftp.retry-backoff-ms", () -> "50");
        r.add("mft.local-work-dir", () -> sftpRoot.resolve("work").toString());
        r.add("mft.local-quarantine-dir", () -> sftpRoot.resolve("local-quarantine").toString());
        r.add("mft.scheduler.enabled", () -> "false");
        r.add("MFT_PGP_PASSPHRASE", () -> "dev-mft-secret-passphrase");
    }

    private void insertApproved(LocalDate date, String ref, String amount) {
        IntegrationAuditLog log = new IntegrationAuditLog();
        log.setCorrelationId("corr-" + ref);
        log.setTransactionReference(ref);
        log.setSourceSystem("BIZAGI");
        log.setTargetSystem("BANTOTAL");
        log.setOperationType("EXECUTE_CORE_TRANSACTION");
        log.setStatus(IntegrationAuditStatus.APPROVED);
        log.setAmount(new BigDecimal(amount));
        log.setCreatedAt(date.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        auditRepository.save(log);
    }

    @Test
    @Order(1)
    void successfulPipelineTransfersPgpAndReconcilesMatched() throws Exception {
        insertApproved(DATE, "ok-1", "100.00");
        insertApproved(DATE, "ok-2", "50.00");

        mockMvc.perform(
                        post("/api/v1/mft/batches/execute")
                                .header("X-API-Key", API_KEY)
                                .param("date", DATE.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TRANSFERRED"))
                .andExpect(jsonPath("$.encrypted").value(true))
                .andExpect(jsonPath("$.recordCount").value(2))
                .andExpect(jsonPath("$.totalAmount").value(150.00))
                .andExpect(jsonPath("$.sha256Checksum").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").exists());

        // MftBatchTransfer TRANSFERRED.
        List<MftBatchTransfer> transferred =
                mftRepository.findByStatus(MftBatchTransferStatus.TRANSFERRED);
        assertThat(transferred).isNotEmpty();
        MftBatchTransfer mft = transferred.get(transferred.size() - 1);
        assertThat(mft.getFileName()).endsWith(".csv.pgp");
        assertThat(mft.getRemotePath()).startsWith("/upload/outbound/");
        assertThat(mft.getSha256Checksum()).hasSize(64);
        assertThat(mft.getRetryCount()).isZero();

        // Remote .csv.pgp exists under /upload/outbound.
        Path remotePgp = sftpRoot.resolve("upload/outbound").resolve(mft.getFileName());
        assertThat(remotePgp).exists();

        // Decrypt remote content; verify structure + checksum + control totals.
        byte[] decrypted = pgpEncryptionService.decrypt(Files.readAllBytes(remotePgp));
        String csv = new String(decrypted, StandardCharsets.UTF_8);
        assertThat(csv).contains("C,2,150.00").contains("D,ok-1,").contains("D,ok-2,");
        assertThat(BatchFileGeneratorService.sha256Hex(decrypted))
                .isEqualTo(mft.getSha256Checksum());

        // Reconciliation PL/pgSQL -> MATCHED.
        Optional<DailyReconciliationSummary> summary =
                reconciliationRepository.findByReconciliationDate(DATE);
        assertThat(summary).isPresent();
        DailyReconciliationSummary s = summary.get();
        assertThat(s.getStatus()).isEqualTo(ReconciliationStatus.MATCHED);
        assertThat(s.getApiApprovedCount()).isEqualTo(2);
        assertThat(s.getMftReportedCount()).isEqualTo(2);
        assertThat(s.getApiTotalAmount()).isEqualByComparingTo("150.00");
        assertThat(s.getMftTotalAmount()).isEqualByComparingTo("150.00");
        assertThat(s.getDiscrepancyAmount()).isEqualByComparingTo("0.00");

        // GET reconciliation endpoint.
        mockMvc.perform(get("/api/v1/mft/reconciliation/" + DATE).header("X-API-Key", API_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MATCHED"))
                .andExpect(jsonPath("$.mftReportedCount").value(2));
    }

    @Test
    @Order(2)
    void sftpFailureMarksQuarantinedAndDoesNotReconcile() throws Exception {
        insertApproved(DATE_Q, "q-1", "100.00");

        // Simulate SFTP send error.
        sshServer.stop();

        mockMvc.perform(
                        post("/api/v1/mft/batches/execute")
                                .header("X-API-Key", API_KEY)
                                .param("date", DATE_Q.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUARANTINED"));

        List<MftBatchTransfer> quarantined =
                mftRepository.findByStatus(MftBatchTransferStatus.QUARANTINED);
        assertThat(quarantined).isNotEmpty();
        MftBatchTransfer mft = quarantined.get(quarantined.size() - 1);
        assertThat(mft.getBatchId()).contains(DATE_Q.toString());
        assertThat(mft.getErrorDetails()).isNotBlank();
        // Not silently dropped: local quarantine artifact retained.
        assertThat(sftpRoot.resolve("local-quarantine").resolve(mft.getFileName())).exists();

        // No reconciliation produced for the failed date.
        assertThat(reconciliationRepository.findByReconciliationDate(DATE_Q)).isEmpty();
    }

    @Test
    @Order(3)
    void executeRequiresApiKey() throws Exception {
        mockMvc.perform(post("/api/v1/mft/batches/execute").param("date", DATE.toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @Order(4)
    void reconciliationNotFoundReturns404() throws Exception {
        mockMvc.perform(get("/api/v1/mft/reconciliation/1999-01-01").header("X-API-Key", API_KEY))
                .andExpect(status().isNotFound());
    }
}
