package com.corebridge.service;

import com.corebridge.api.BizagiTransactionRequest;
import com.corebridge.api.BizagiTransactionResponse;
import com.corebridge.config.CorrelationContext;
import com.corebridge.domain.IdempotencyService;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditService;
import com.corebridge.domain.IntegrationAuditStatus;
import com.corebridge.soap.BantotalSoapClient;
import com.corebridge.soap.BantotalSoapFaultException;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orquestación Bizagi → CoreBridge → Bantotal.
 *
 * <p>Flujo: (1) verifica idempotencia vía {@link IdempotencyService} ({@code 409 Conflict} si ya
 * existe); (2) registra entrada {@code RECEIVED} en {@link IntegrationAuditService} con payload
 * JSON serializado y monto; (3) transforma DTO REST a {@code ExecuteCoreTransactionRequest}
 * (JAXB/XML) y llama a {@link BantotalSoapClient}; (4) persiste {@code APPROVED} o {@code REJECTED}
 * ({@code FAILED} ante fallo técnico SOAP). {@code correlationId} se propaga. Auditoría de fallo
 * con {@code REQUIRES_NEW} (no se revierte).
 */
@Service
public class TransactionOrchestrationService {

    public static final String SOURCE_SYSTEM = "BIZAGI";
    public static final String TARGET_SYSTEM = "BANTOTAL";
    public static final String OPERATION_TYPE = "EXECUTE_CORE_TRANSACTION";

    private final IdempotencyService idempotencyService;
    private final IntegrationAuditService auditService;
    private final IntegrationAuditLogRepository auditLogRepository;
    private final BantotalSoapClient bantotalSoapClient;
    private final BizagiBantotalMapper mapper;
    private final ObjectMapper objectMapper;

    public TransactionOrchestrationService(
            IdempotencyService idempotencyService,
            IntegrationAuditService auditService,
            IntegrationAuditLogRepository auditLogRepository,
            BantotalSoapClient bantotalSoapClient,
            BizagiBantotalMapper mapper,
            ObjectMapper objectMapper) {
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
        this.auditLogRepository = auditLogRepository;
        this.bantotalSoapClient = bantotalSoapClient;
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    /**
     * Procesa una transacción inbound Bizagi contra Bantotal.
     *
     * @param request DTO Bizagi validado.
     * @return resultado hacia Bizagi ({@code APPROVED}/{@code REJECTED}).
     * @throws com.corebridge.domain.DuplicateTransactionException si {@code transactionReference}
     *     ya existe (HTTP 409).
     * @throws BantotalSoapFaultException fallo técnico SOAP (502).
     */
    @Transactional
    public BizagiTransactionResponse process(BizagiTransactionRequest request) {
        String correlationId = correlationId();
        String transactionReference = request.transactionReference();

        // 1. Idempotency: reject duplicates before any Core Banking transaction (409).
        idempotencyService.assertNotDuplicate(transactionReference);

        String jsonPayload = serialize(request);

        // 2. Record inbound RECEIVED with serialized JSON payload + amount.
        auditService.recordInbound(
                correlationId,
                transactionReference,
                SOURCE_SYSTEM,
                TARGET_SYSTEM,
                OPERATION_TYPE,
                request.amount(),
                jsonPayload);

        // 3. Transform REST DTO -> JAXB and call Bantotal SOAP.
        var soapRequest = mapper.toSoapRequest(correlationId, request);

        ExecuteCoreTransactionResponse soapResponse;
        try {
            soapResponse = bantotalSoapClient.executeCoreTransaction(soapRequest);
        } catch (BantotalSoapFaultException ex) {
            // 4a. Technical SOAP failure -> FAILED (REQUIRES_NEW) + propagate (502).
            if (ex.isTechnicalSoap()) {
                auditService.recordFailure(
                        correlationId,
                        transactionReference,
                        TARGET_SYSTEM,
                        TARGET_SYSTEM,
                        OPERATION_TYPE,
                        request.amount(),
                        jsonPayload,
                        ex.getMessage());
            }
            throw ex;
        }

        boolean approved = BantotalSoapClient.isApproved(soapResponse);
        IntegrationAuditStatus auditStatus =
                approved ? IntegrationAuditStatus.APPROVED : IntegrationAuditStatus.REJECTED;

        String responsePayload = serialize(soapResponse);

        // 4b. Persist outbound SOAP response: APPROVED or REJECTED.
        auditService.recordOutbound(
                correlationId,
                transactionReference,
                TARGET_SYSTEM,
                SOURCE_SYSTEM,
                OPERATION_TYPE,
                request.amount(),
                jsonPayload,
                responsePayload,
                auditStatus);

        return mapper.toResponse(correlationId, transactionReference, soapResponse);
    }

    /** Busca una transacción por referencia (GET). */
    public Optional<IntegrationAuditLog> findByTransactionReference(String transactionReference) {
        return auditLogRepository.findByTransactionReference(transactionReference);
    }

    /**
     * @return correlationId actual (MDC/context) o un UUIDv4 si falta.
     */
    private String correlationId() {
        return CorrelationContext.getCorrelationId().orElseGet(() -> UUID.randomUUID().toString());
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return String.valueOf(value);
        }
    }
}
