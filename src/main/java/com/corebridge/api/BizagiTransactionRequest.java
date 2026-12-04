package com.corebridge.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DTO inmutable inbound de Bizagi BPM para integración Bantotal. Validaciones Jakarta.
 *
 * @param transactionReference referencia única/idempotencia (`@NotBlank`, máx 64).
 * @param customerDocumentType tipo de documento del cliente (`@NotBlank`, máx 32).
 * @param customerDocumentNumber número de documento del cliente (`@NotBlank`, máx 64).
 * @param accountNumber número de cuenta (`@NotBlank`, máx 32).
 * @param operationCode código de operación core (`@NotBlank`, máx 64).
 * @param amount monto (`@NotNull`, `@Positive`).
 * @param currency moneda ISO (`@NotBlank`, máx 3).
 * @param valueDate fecha valor (`@NotNull`).
 */
public record BizagiTransactionRequest(
        @NotBlank @Size(max = 64) String transactionReference,
        @NotBlank @Size(max = 32) String customerDocumentType,
        @NotBlank @Size(max = 64) String customerDocumentNumber,
        @NotBlank @Size(max = 32) String accountNumber,
        @NotBlank @Size(max = 64) String operationCode,
        @NotNull @Positive BigDecimal amount,
        @NotBlank @Size(max = 3) String currency,
        @NotNull LocalDate valueDate) {}
