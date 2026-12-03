package com.corebridge.domain;

import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Comprobaciones de idempotencia contra {@code integration_audit_log.transaction_reference}.
 *
 * <p>Un duplicado es un registro previo con el mismo {@code transactionReference} en estado {@code
 * APPROVED} o {@code RECEIVED}. Los webhooks Bizagi duplicados no disparan transacciones Core
 * Banking dobles.
 */
@Service
public class IdempotencyService {

    private final IntegrationAuditLogRepository repository;

    public IdempotencyService(IntegrationAuditLogRepository repository) {
        this.repository = repository;
    }

    /** Devuelve el registro existente para {@code transactionReference}, si lo hay. */
    public Optional<IntegrationAuditLog> findExisting(String transactionReference) {
        return repository.findByTransactionReference(transactionReference);
    }

    /**
     * Devuelve el registro duplicado existente cuando {@code transactionReference} ya existe y está
     * {@code APPROVED} o {@code RECEIVED}; si no, vacío.
     */
    public Optional<IntegrationAuditLog> findDuplicate(String transactionReference) {
        return repository
                .findByTransactionReference(transactionReference)
                .filter(IdempotencyService::isDuplicateState);
    }

    /** Si {@code transactionReference} ya existe en un estado elegible de duplicado. */
    public boolean isDuplicate(String transactionReference) {
        return findDuplicate(transactionReference).isPresent();
    }

    /**
     * Devuelve el registro duplicado existente, o vacío. Alias de conveniencia de {@link
     * #findDuplicate(String)}.
     */
    public Optional<IntegrationAuditLog> checkDuplicate(String transactionReference) {
        return findDuplicate(transactionReference);
    }

    /**
     * Lanza {@link DuplicateTransactionException} si {@code transactionReference} ya existe y está
     * {@code APPROVED} o {@code RECEIVED}.
     */
    public void assertNotDuplicate(String transactionReference) {
        findDuplicate(transactionReference)
                .ifPresent(
                        existing -> {
                            throw new DuplicateTransactionException(transactionReference);
                        });
    }

    private static boolean isDuplicateState(IntegrationAuditLog log) {
        return log.getStatus() == IntegrationAuditStatus.APPROVED
                || log.getStatus() == IntegrationAuditStatus.RECEIVED;
    }
}
