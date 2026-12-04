package com.corebridge.mft;

import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Genera el archivo plano de conciliación MFT.
 *
 * <p>Consulta transacciones {@code APPROVED} de la fecha indicada en {@code integration_audit_log}
 * y produce un CSV/posicional UTF-8 con tres tipos de registro:
 *
 * <ul>
 *   <li>cabecera {@code H,batchId,batchDate,recordCount,totalAmount}
 *   <li>detalle {@code
 *       D,transactionReference,correlationId,sourceSystem,targetSystem,operationType,amount,createdAt}
 *   <li>control {@code C,recordCount,totalAmount}
 * </ul>
 *
 * <p>Calcula el checksum {@code SHA-256} del archivo. Los campos se escapan según RFC 4180.
 */
@Service
public class BatchFileGeneratorService {

    /** Prefijo de identificador de lote. */
    public static final String BATCH_ID_PREFIX = "BATCH";

    /** Tipo de registro cabecera. */
    public static final char HEADER_RECORD = 'H';

    /** Tipo de registro detalle. */
    public static final char DETAIL_RECORD = 'D';

    /** Tipo de registro de control. */
    public static final char CONTROL_RECORD = 'C';

    /** Salto de línea (estilo UNIX, UTF-8). */
    public static final String LINE_SEPARATOR = "\n";

    private final IntegrationAuditLogRepository auditLogRepository;

    public BatchFileGeneratorService(IntegrationAuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    /**
     * Genera el lote para una fecha.
     *
     * @param batchDate fecha de negocio (transacciones {@code APPROVED} creadas ese día, UTC).
     * @return lote con contenido, checksum, conteo y total.
     */
    public BatchFile generateBatch(LocalDate batchDate) {
        return generateBatch(batchDate, newBatchId(batchDate));
    }

    /**
     * Genera el lote para una fecha con un {@code batchId} explícito.
     *
     * @param batchDate fecha de negocio.
     * @param batchId identificador único del lote.
     * @return lote con contenido, checksum, conteo y total.
     */
    public BatchFile generateBatch(LocalDate batchDate, String batchId) {
        Instant from = batchDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = batchDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<IntegrationAuditLog> approved =
                auditLogRepository.findByStatusAndCreatedAtRange(
                        IntegrationAuditStatus.APPROVED, from, to);

        // Stable ordering for a deterministic, reproducible file.
        List<IntegrationAuditLog> ordered = new ArrayList<>(approved);
        ordered.sort(
                Comparator.comparing(IntegrationAuditLog::getCreatedAt)
                        .thenComparing(IntegrationAuditLog::getTransactionReference));

        BigDecimal totalAmount = BigDecimal.ZERO;
        for (IntegrationAuditLog log : ordered) {
            totalAmount = totalAmount.add(amountOf(log));
        }
        totalAmount = totalAmount.setScale(2, RoundingMode.HALF_UP);
        int recordCount = ordered.size();

        String fileName = batchId.toLowerCase() + ".csv";

        StringBuilder sb = new StringBuilder();
        // Header.
        sb.append(HEADER_RECORD)
                .append(',')
                .append(csv(batchId))
                .append(',')
                .append(batchDate)
                .append(',')
                .append(recordCount)
                .append(',')
                .append(totalAmount.toPlainString())
                .append(LINE_SEPARATOR);

        // Detail.
        for (IntegrationAuditLog log : ordered) {
            sb.append(DETAIL_RECORD)
                    .append(',')
                    .append(csv(log.getTransactionReference()))
                    .append(',')
                    .append(csv(log.getCorrelationId()))
                    .append(',')
                    .append(csv(log.getSourceSystem()))
                    .append(',')
                    .append(csv(log.getTargetSystem()))
                    .append(',')
                    .append(csv(log.getOperationType()))
                    .append(',')
                    .append(amountOf(log).toPlainString())
                    .append(',')
                    .append(log.getCreatedAt())
                    .append(LINE_SEPARATOR);
        }

        // Control.
        sb.append(CONTROL_RECORD)
                .append(',')
                .append(recordCount)
                .append(',')
                .append(totalAmount.toPlainString())
                .append(LINE_SEPARATOR);

        byte[] content = sb.toString().getBytes(StandardCharsets.UTF_8);
        String sha256 = sha256Hex(content);

        return new BatchFile(
                batchId, batchDate, fileName, content, sha256, recordCount, totalAmount);
    }

    /**
     * @return nuevo identificador de lote único.
     */
    public static String newBatchId(LocalDate batchDate) {
        return BATCH_ID_PREFIX + "-" + batchDate + "-" + UUID.randomUUID();
    }

    private static BigDecimal amountOf(IntegrationAuditLog log) {
        BigDecimal amount = log.getAmount();
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
    }

    /** Escapa un campo CSV según RFC 4180 (comillas, comas, saltos de línea). */
    static String csv(String value) {
        if (value == null) {
            return "";
        }
        String s = value;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    /**
     * @return SHA-256 hex (minúscula) del contenido.
     */
    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }
}
