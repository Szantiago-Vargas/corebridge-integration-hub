package com.corebridge.api;

import java.time.Instant;

/**
 * DTO inmutable outbound hacia Bizagi con el resultado del core Bantotal.
 *
 * @param correlationId `X-Correlation-ID` propagado.
 * @param transactionReference referencia de la transacción.
 * @param coreTransactionId id de transacción asignado por Bantotal.
 * @param status estado interno (`APPROVED`, `REJECTED`, `FAILED`).
 * @param returnCode código de retorno bancario (`00`=aprobado).
 * @param message mensaje/resultado.
 * @param processedAt timestamp de procesamiento (ISO-8601).
 */
public record BizagiTransactionResponse(
        String correlationId,
        String transactionReference,
        String coreTransactionId,
        String status,
        String returnCode,
        String message,
        Instant processedAt) {}
