package com.corebridge.mft;

import com.corebridge.config.CorrelationContext;
import com.corebridge.domain.DailyReconciliationSummaryRepository;
import com.corebridge.domain.MftBatchTransfer;
import com.corebridge.domain.MftBatchTransferRepository;
import com.corebridge.domain.MftBatchTransferStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Orquestador del cierre diario MFT (estilo GoAnywhere MFT).
 *
 * <p>Flujo ({@link #executeDailyClose(LocalDate)}):
 *
 * <ol>
 *   <li>Genera el archivo batch de transacciones {@code APPROVED} de la fecha ({@link
 *       BatchFileGeneratorService}) con checksum SHA-256 y persiste {@code GENERATED} en {@code
 *       mft_batch_transfers}.
 *   <li>Cifra el archivo PGP simétrico ({@link PgpEncryptionService}) → {@code .csv.pgp}, {@code
 *       ENCRYPTED}.
 *   <li>Transfiere por SFTP al {@code /upload/outbound} ({@link SftpTransferClient}, reintentos) y
 *       valida re-descargando + descifrando + verificando checksum SHA-256. En éxito {@code
 *       TRANSFERRED}.
 *   <li>Si transferencia o validación fallan tras reintentos, mueve el archivo local/remoto a
 *       {@code /upload/quarantine}, marca {@code QUARANTINED} con detalle y <b>no</b> concilia (sin
 *       fallos silenciosos).
 *   <li>En éxito invoca {@code reconcile_daily_batch(targetDate)} (PL/pgSQL, {@code
 *       daily_reconciliation_summary}).
 * </ol>
 *
 * <p>{@code correlation_id} se propaga ({@link CorrelationContext}); {@code mft_batch_transfers.
 * created_at} se fija a la fecha del lote para la conciliación PL/pgSQL.
 */
@Service
public class MftOrchestrationService {

    /** Sistema origen en auditoría MFT. */
    public static final String SOURCE_SYSTEM = "COREBRIDGE";

    /** Sistema destino en auditoría MFT. */
    public static final String TARGET_SYSTEM = "MFT_SFTP";

    private static final Logger log = LoggerFactory.getLogger(MftOrchestrationService.class);

    private final BatchFileGeneratorService batchFileGenerator;
    private final PgpEncryptionService pgpEncryptionService;
    private final SftpTransferClient sftpTransferClient;
    private final MftBatchTransferRepository mftBatchTransferRepository;
    private final DailyReconciliationSummaryRepository reconciliationRepository;
    private final Path localWorkDir;
    private final Path localQuarantineDir;

    public MftOrchestrationService(
            BatchFileGeneratorService batchFileGenerator,
            PgpEncryptionService pgpEncryptionService,
            SftpTransferClient sftpTransferClient,
            MftBatchTransferRepository mftBatchTransferRepository,
            DailyReconciliationSummaryRepository reconciliationRepository,
            @Value("${mft.local-work-dir:${java.io.tmpdir}/corebridge-mft}") String localWorkDir,
            @Value("${mft.local-quarantine-dir:${java.io.tmpdir}/corebridge-mft-quarantine}")
                    String localQuarantineDir) {
        this.batchFileGenerator = batchFileGenerator;
        this.pgpEncryptionService = pgpEncryptionService;
        this.sftpTransferClient = sftpTransferClient;
        this.mftBatchTransferRepository = mftBatchTransferRepository;
        this.reconciliationRepository = reconciliationRepository;
        this.localWorkDir = Path.of(localWorkDir);
        this.localQuarantineDir = Path.of(localQuarantineDir);
    }

    /**
     * Ejecuta el cierre diario MFT para una fecha.
     *
     * @param targetDate fecha de negocio (transacciones {@code APPROVED} ese día, UTC).
     * @return registro {@code mft_batch_transfers} con estado final ({@code TRANSFERRED} o {@code
     *     QUARANTINED}).
     */
    public MftBatchTransfer executeDailyClose(LocalDate targetDate) {
        String correlationId =
                CorrelationContext.getCorrelationId().orElseGet(() -> UUID.randomUUID().toString());
        String batchId = BatchFileGeneratorService.newBatchId(targetDate);

        // 1. Generate batch file (APPROVED for date) + SHA-256.
        BatchFile batch = batchFileGenerator.generateBatch(targetDate, batchId);

        Path localCsv = null;
        Path localPgp = null;
        byte[] encrypted = null;
        String pgpFileName = batch.fileName() + PgpEncryptionService.PGP_SUFFIX;

        try {
            Files.createDirectories(localWorkDir);
            localCsv = localWorkDir.resolve(batch.fileName());
            Files.write(localCsv, batch.content());
        } catch (IOException ex) {
            // Cannot even write local artifact; record FAILED + quarantine without silent drop.
            MftBatchTransfer failed = baseTransfer(batch, correlationId, targetDate, pgpFileName);
            failed.setStatus(MftBatchTransferStatus.QUARANTINED);
            failed.setEncrypted(false);
            failed.setErrorDetails("No se pudo escribir artefacto local: " + ex.getMessage());
            return mftBatchTransferRepository.save(failed);
        }

        // Persist GENERATED.
        MftBatchTransfer transfer =
                baseTransfer(batch, correlationId, targetDate, batch.fileName());
        transfer.setStatus(MftBatchTransferStatus.GENERATED);
        transfer = mftBatchTransferRepository.save(transfer);

        try {
            // 2. Encrypt PGP -> .csv.pgp.
            encrypted = pgpEncryptionService.encrypt(batch.content(), batch.fileName());
            localPgp = localWorkDir.resolve(pgpFileName);
            Files.write(localPgp, encrypted);
            transfer.setEncrypted(true);
            transfer.setFileName(pgpFileName);
            transfer.setStatus(MftBatchTransferStatus.ENCRYPTED);
            transfer = mftBatchTransferRepository.save(transfer);

            // 3. Transfer to remote /upload/outbound + validate (re-download + decrypt + checksum).
            String remoteDir = sftpTransferClient.getRemoteOutbound();
            String remotePath = SftpTransferClient.normalize(remoteDir) + "/" + pgpFileName;

            sftpTransferClient.putWithRetry(encrypted, remotePath);

            byte[] downloaded = sftpTransferClient.getWithRetry(remotePath);
            byte[] decrypted = pgpEncryptionService.decrypt(downloaded);
            String remoteChecksum = BatchFileGeneratorService.sha256Hex(decrypted);
            if (!batch.sha256Checksum().equals(remoteChecksum)) {
                throw new MftTransferException(
                        "Validación SHA-256 remota falló: esperado="
                                + batch.sha256Checksum()
                                + " obtenido="
                                + remoteChecksum,
                        null);
            }
            if (decrypted.length != batch.content().length) {
                throw new MftTransferException(
                        "Validación de tamaño remota falló: esperado="
                                + batch.content().length
                                + " obtenido="
                                + decrypted.length,
                        null);
            }

            transfer.setStatus(MftBatchTransferStatus.TRANSFERRED);
            transfer.setRemotePath(remotePath);
            transfer.setErrorDetails(null);
            transfer = mftBatchTransferRepository.save(transfer);
        } catch (RuntimeException | IOException ex) {
            // 4a. Transfer/validation failed after retries -> quarantine + record (no silent drop).
            return quarantine(transfer, encrypted, pgpFileName, localPgp, ex);
        }

        // 4b. Reconciliation PL/pgSQL (mft TRANSFERRED already committed).
        try {
            reconciliationRepository.reconcileDailyBatch(targetDate);
        } catch (RuntimeException ex) {
            // Reconciliation failure is recorded, not silent; batch remains TRANSFERRED.
            transfer.setErrorDetails(
                    "Conciliación reconcile_daily_batch falló: " + ex.getMessage());
            transfer = mftBatchTransferRepository.save(transfer);
            log.error("reconcile_daily_batch falló para {} corr={}", targetDate, correlationId, ex);
            throw ex;
        }

        return transfer;
    }

    private MftBatchTransfer quarantine(
            MftBatchTransfer transfer,
            byte[] encrypted,
            String pgpFileName,
            Path localPgp,
            Exception cause) {
        String error =
                "Transferencia/validación MFT falló; enviado a cuarentena: " + cause.getMessage();

        // Move local encrypted artifact to local quarantine (best-effort).
        try {
            Files.createDirectories(localQuarantineDir);
            if (localPgp != null && Files.exists(localPgp)) {
                Files.move(
                        localPgp,
                        localQuarantineDir.resolve(pgpFileName),
                        StandardCopyOption.REPLACE_EXISTING);
            } else if (encrypted != null) {
                Files.write(localQuarantineDir.resolve(pgpFileName), encrypted);
            }
        } catch (IOException localEx) {
            error = error + " | local quarantine: " + localEx.getMessage();
        }

        // Move remote artifact to remote /upload/quarantine (best-effort) + re-upload + cleanup.
        String remoteOutbound =
                SftpTransferClient.normalize(sftpTransferClient.getRemoteOutbound());
        String remoteQuarantine =
                SftpTransferClient.normalize(sftpTransferClient.getRemoteQuarantine());
        String remoteOutboundPath = remoteOutbound + "/" + pgpFileName;
        String remoteQuarantinePath = remoteQuarantine + "/" + pgpFileName;
        try {
            sftpTransferClient.renameWithRetry(remoteOutboundPath, remoteQuarantinePath);
            transfer.setRemotePath(remoteQuarantinePath);
        } catch (RuntimeException renameEx) {
            // If there's no remote outbound object, push the local encrypted artifact to
            // quarantine.
            try {
                if (encrypted != null) {
                    sftpTransferClient.quarantineWithRetry(encrypted, pgpFileName);
                }
                transfer.setRemotePath(remoteQuarantinePath);
            } catch (RuntimeException qEx) {
                error = error + " | remote quarantine: " + qEx.getMessage();
            }
        }
        sftpTransferClient.removeQuietly(remoteOutboundPath);

        transfer.setStatus(MftBatchTransferStatus.QUARANTINED);
        transfer.setErrorDetails(error);
        MftBatchTransfer saved = mftBatchTransferRepository.save(transfer);
        log.error(
                "MFT lote {} QUARANTINED corr={}: {}",
                transfer.getBatchId(),
                transfer.getCorrelationId(),
                error);
        return saved;
    }

    private MftBatchTransfer baseTransfer(
            BatchFile batch, String correlationId, LocalDate targetDate, String fileName) {
        MftBatchTransfer transfer = new MftBatchTransfer();
        transfer.setBatchId(batch.batchId());
        transfer.setCorrelationId(correlationId);
        transfer.setFileName(fileName);
        transfer.setSha256Checksum(batch.sha256Checksum());
        transfer.setEncrypted(false);
        transfer.setRecordCount(batch.recordCount());
        transfer.setTotalAmount(batch.totalAmount());
        transfer.setRetryCount(0);
        // created_at on target date so reconcile_daily_batch(created_at::date = p_target_date)
        // matches.
        transfer.setCreatedAt(targetDate.atStartOfDay(ZoneOffset.UTC).toInstant());
        return transfer;
    }
}
