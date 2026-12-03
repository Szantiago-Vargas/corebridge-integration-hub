package com.corebridge.domain;

/**
 * Lanzada cuando el {@code transactionReference} de una transacción inbound ya existe y está en un
 * estado elegible de duplicado ({@code APPROVED} o {@code RECEIVED}). Mapeada a HTTP 409 Conflict
 * para que webhooks Bizagi duplicados nunca disparen una segunda transacción Core Banking.
 */
public class DuplicateTransactionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String transactionReference;

    public DuplicateTransactionException(String transactionReference) {
        super("Duplicate transactionReference: " + transactionReference);
        this.transactionReference = transactionReference;
    }

    public String getTransactionReference() {
        return transactionReference;
    }
}
