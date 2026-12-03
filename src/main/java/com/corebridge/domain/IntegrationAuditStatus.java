package com.corebridge.domain;

/** Estado del ciclo de vida de una entrada {@link IntegrationAuditLog}. */
public enum IntegrationAuditStatus {
    /** Petición inbound recibida y persistida antes de procesar. */
    RECEIVED,
    /** Transacción core aprobada por el core Bantotal. */
    APPROVED,
    /** Transacción core rechazada por el core Bantotal. */
    REJECTED,
    /** Procesamiento fallido (fallo técnico, SOAP fault, transacción revertida). */
    FAILED
}
