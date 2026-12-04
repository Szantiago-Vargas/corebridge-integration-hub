package com.corebridge.api;

import com.corebridge.domain.IdempotencyService;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditService;
import com.corebridge.service.TransactionOrchestrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Endpoint inbound de integración (p. ej. webhook Bizagi BPM). Requiere {@code X-API-Key}. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Integration", description = "Integración Bizagi → CoreBridge → Bantotal")
public class IntegrationController {

    private final IdempotencyService idempotencyService;
    private final IntegrationAuditService auditService;
    private final TransactionOrchestrationService orchestrationService;

    public IntegrationController(
            IdempotencyService idempotencyService,
            IntegrationAuditService auditService,
            TransactionOrchestrationService orchestrationService) {
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
        this.orchestrationService = orchestrationService;
    }

    @PostMapping("/transactions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Registrar transacción inbound (webhook Bizagi, sin orquestación core)")
    public TransactionAck submit(@Valid @RequestBody TransactionRequest request) {
        // Reject duplicate Bizagi webhooks before any Core Banking transaction.
        idempotencyService.assertNotDuplicate(request.transactionReference());

        IntegrationAuditLog saved =
                auditService.recordInbound(
                        request.correlationId(),
                        request.transactionReference(),
                        request.sourceSystem(),
                        request.targetSystem(),
                        request.operationType(),
                        request.amount(),
                        request.requestPayload());

        return new TransactionAck(
                saved.getId(), saved.getTransactionReference(), saved.getCorrelationId());
    }

    /** Orquesta Bizagi → Bantotal. `POST /api/v1/integrations/bantotal/transactions`. */
    @PostMapping(
            value = "/integrations/bantotal/transactions",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            summary = "Ejecutar transacción Bantotal",
            description =
                    "Verifica idempotencia, registra RECEIVED, llama SOAP Bantotal, persiste APPROVED/REJECTED/FAILED.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "202",
                description = "Transacción procesada (APPROVED/REJECTED)",
                content =
                        @Content(
                                schema =
                                        @Schema(implementation = BizagiTransactionResponse.class))),
        @ApiResponse(
                responseCode = "400",
                description = "Validación fallida",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(
                responseCode = "401",
                description = "X-API-Key inválido/ausente",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(
                responseCode = "409",
                description = "transactionReference duplicada",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Rechazo funcional del Core Bantotal",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
        @ApiResponse(
                responseCode = "502",
                description = "Fallo técnico SOAP con Bantotal",
                content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    })
    public BizagiTransactionResponse bantotalTransaction(
            @Valid @RequestBody BizagiTransactionRequest request) {
        return orchestrationService.process(request);
    }

    /** `GET /api/v1/integrations/transactions/{transactionReference}`. */
    @GetMapping(
            value = "/integrations/transactions/{transactionReference}",
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Consultar transacción por referencia",
            description = "Devuelve el registro de auditoría de integration_audit_log.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Encontrada",
                content = @Content(schema = @Schema(implementation = IntegrationAuditLog.class))),
        @ApiResponse(responseCode = "401", description = "X-API-Key inválido/ausente"),
        @ApiResponse(responseCode = "404", description = "No encontrada")
    })
    public ResponseEntity<IntegrationAuditLog> getTransaction(
            @Parameter(description = "transactionReference única", required = true) @PathVariable
                    String transactionReference) {
        return orchestrationService
                .findByTransactionReference(transactionReference)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
