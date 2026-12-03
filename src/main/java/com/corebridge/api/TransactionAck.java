package com.corebridge.api;

import java.util.UUID;

/** Confirmación devuelta para una transacción inbound aceptada. */
public record TransactionAck(UUID id, String transactionReference, String correlationId) {}
