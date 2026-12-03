package com.corebridge.domain;

import java.math.BigDecimal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia transaccional de auditoría en {@code integration_audit_log}.
 *
 * <p>Todo método usa {@link Propagation#REQUIRES_NEW}: los registros de auditoría (incluido el
 * logging de fallos) se escriben en una transacción independiente y <b>nunca se revierten</b>
 * cuando la transacción del llamador hace rollback por una excepción de negocio/técnica. Según
 * AGENTS.md, sin fallos silenciosos.
 */
@Service
public class IntegrationAuditService {

    private final IntegrationAuditLogRepository repository;

    public IntegrationAuditService(IntegrationAuditLogRepository repository) {
        this.repository = repository;
    }

    /** Registra una petición inbound (status {@code RECEIVED}) en una nueva transacción. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IntegrationAuditLog recordInbound(
            String correlationId,
            String transactionReference,
            String sourceSystem,
            String targetSystem,
            String operationType,
            BigDecimal amount,
            String requestPayload) {
        IntegrationAuditLog log = new IntegrationAuditLog();
        log.setCorrelationId(correlationId);
        log.setTransactionReference(transactionReference);
        log.setSourceSystem(sourceSystem);
        log.setTargetSystem(targetSystem);
        log.setOperationType(operationType);
        log.setStatus(IntegrationAuditStatus.RECEIVED);
        log.setAmount(amount);
        log.setRequestPayload(requestPayload);
        return repository.save(log);
    }

    /**
     * Registra una respuesta SOAP outbound en una nueva transacción; actualiza la fila si existe.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IntegrationAuditLog recordOutbound(
            String correlationId,
            String transactionReference,
            String sourceSystem,
            String targetSystem,
            String operationType,
            BigDecimal amount,
            String requestPayload,
            String responsePayload,
            IntegrationAuditStatus status) {
        return repository
                .findByTransactionReference(transactionReference)
                .map(
                        existing -> {
                            existing.setResponsePayload(responsePayload);
                            if (status != null) {
                                existing.setStatus(status);
                            }
                            existing.setErrorMessage(null);
                            return repository.save(existing);
                        })
                .orElseGet(
                        () -> {
                            IntegrationAuditLog log = new IntegrationAuditLog();
                            log.setCorrelationId(correlationId);
                            log.setTransactionReference(transactionReference);
                            log.setSourceSystem(sourceSystem);
                            log.setTargetSystem(targetSystem);
                            log.setOperationType(operationType);
                            log.setAmount(amount);
                            log.setRequestPayload(requestPayload);
                            log.setResponsePayload(responsePayload);
                            log.setStatus(
                                    status != null ? status : IntegrationAuditStatus.APPROVED);
                            return repository.save(log);
                        });
    }

    /**
     * Registra un error (status {@code FAILED}) en una nueva transacción para que la fila de
     * auditoría sobreviva aunque la transacción envolvente haga rollback. Upsert sobre {@code
     * transactionReference}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IntegrationAuditLog recordFailure(
            String correlationId,
            String transactionReference,
            String sourceSystem,
            String targetSystem,
            String operationType,
            BigDecimal amount,
            String requestPayload,
            String errorMessage) {
        return repository
                .findByTransactionReference(transactionReference)
                .map(
                        existing -> {
                            existing.setStatus(IntegrationAuditStatus.FAILED);
                            existing.setErrorMessage(errorMessage);
                            return repository.save(existing);
                        })
                .orElseGet(
                        () -> {
                            IntegrationAuditLog log = new IntegrationAuditLog();
                            log.setCorrelationId(correlationId);
                            log.setTransactionReference(transactionReference);
                            log.setSourceSystem(sourceSystem);
                            log.setTargetSystem(targetSystem);
                            log.setOperationType(operationType);
                            log.setStatus(IntegrationAuditStatus.FAILED);
                            log.setAmount(amount);
                            log.setRequestPayload(requestPayload);
                            log.setErrorMessage(errorMessage);
                            return repository.save(log);
                        });
    }
}
