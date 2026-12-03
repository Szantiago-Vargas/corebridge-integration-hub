package com.corebridge.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA de {@link IntegrationAuditLog}. */
@Repository
public interface IntegrationAuditLogRepository extends JpaRepository<IntegrationAuditLog, UUID> {

    /** Búsqueda de idempotencia; {@code transaction_reference} es UNIQUE. */
    Optional<IntegrationAuditLog> findByTransactionReference(String transactionReference);

    /** Filtrar por status. */
    List<IntegrationAuditLog> findByStatus(IntegrationAuditStatus status);

    /** Filtrar por correlation id. */
    List<IntegrationAuditLog> findByCorrelationId(String correlationId);

    /**
     * Filtrar por status + rango de fecha de creación (límite inferior inclusivo, superior
     * exclusivo).
     */
    List<IntegrationAuditLog> findByStatusAndCreatedAtBetween(
            IntegrationAuditStatus status, Instant from, Instant to);

    /** Variante JPQL explícita para filtrar por status + fecha. */
    @Query(
            "SELECT a FROM IntegrationAuditLog a "
                    + "WHERE a.status = :status AND a.createdAt >= :from AND a.createdAt < :to "
                    + "ORDER BY a.createdAt ASC")
    List<IntegrationAuditLog> findByStatusAndCreatedAtRange(
            @Param("status") IntegrationAuditStatus status,
            @Param("from") Instant from,
            @Param("to") Instant to);
}
