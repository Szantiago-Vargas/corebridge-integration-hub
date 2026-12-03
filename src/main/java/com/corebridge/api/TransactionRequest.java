package com.corebridge.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** Payload mínimo inbound para {@code POST /api/v1/transactions}. */
public record TransactionRequest(
        @NotBlank @Size(max = 64) String correlationId,
        @NotBlank @Size(max = 64) String transactionReference,
        @NotBlank @Size(max = 32) String sourceSystem,
        @NotBlank @Size(max = 32) String targetSystem,
        @NotBlank @Size(max = 64) String operationType,
        @NotNull @DecimalMin("0.00") BigDecimal amount,
        String requestPayload) {}
