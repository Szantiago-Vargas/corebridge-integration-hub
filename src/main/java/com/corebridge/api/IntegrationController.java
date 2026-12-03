package com.corebridge.api;

import com.corebridge.domain.IdempotencyService;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Endpoint inbound de integración (p. ej. webhook Bizagi BPM). Requiere {@code X-API-Key}. */
@RestController
@RequestMapping("/api/v1")
public class IntegrationController {

    private final IdempotencyService idempotencyService;
    private final IntegrationAuditService auditService;

    public IntegrationController(
            IdempotencyService idempotencyService, IntegrationAuditService auditService) {
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
    }

    @PostMapping("/transactions")
    @ResponseStatus(HttpStatus.ACCEPTED)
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
}
