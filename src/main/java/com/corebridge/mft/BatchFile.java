package com.corebridge.mft;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Lote batch MFT generado. Archivo plano CSV/posicional con cabecera, detalle y registro de
 * control; {@code sha256Checksum} es el SHA-256 (hex minúscula) del contenido UTF-8.
 *
 * @param batchId identificador único del lote.
 * @param batchDate fecha de negocio del lote.
 * @param fileName nombre de archivo base ({@code .csv}).
 * @param content bytes UTF-8 del archivo plano.
 * @param sha256Checksum SHA-256 hex del contenido.
 * @param recordCount número de transacciones aprobadas incluidas.
 * @param totalAmount suma de montos ({@code NUMERIC(18,2)}).
 */
public record BatchFile(
        String batchId,
        LocalDate batchDate,
        String fileName,
        byte[] content,
        String sha256Checksum,
        int recordCount,
        BigDecimal totalAmount) {}
