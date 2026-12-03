package com.corebridge.config;

import java.util.Optional;

/**
 * Contenedor thread-safe del {@code X-Correlation-ID} actual. Respaldado por {@link ThreadLocal};
 * el mismo valor también se coloca en SLF4J MDC bajo {@code correlationId}. Siempre {@link
 * #clear()} en un bloque {@code finally} para no filtrar estado entre hilos de request pooled.
 */
public final class CorrelationContext {

    /** Nombre del header HTTP. */
    public static final String CORRELATION_ID_HEADER = "X-Correlation-ID";

    /** Clave SLF4J MDC. */
    public static final String CORRELATION_ID_MDC_KEY = "correlationId";

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private CorrelationContext() {}

    public static void setCorrelationId(String correlationId) {
        CURRENT.set(correlationId);
    }

    public static Optional<String> getCorrelationId() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void clear() {
        CURRENT.remove();
    }
}
