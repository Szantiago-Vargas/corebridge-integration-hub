package com.corebridge.soap;

import org.springframework.http.HttpStatus;

/**
 * Excepción de integración Bantotal. Distingue **fallos técnicos SOAP** ({@link
 * FaultType#TECHNICAL_SOAP} → HTTP 502 Bad Gateway) de **rechazos funcionales del Core** ({@link
 * FaultType#FUNCTIONAL_REJECTION} → HTTP 422 Unprocessable Entity). Se registra en {@code
 * GlobalExceptionHandler} con {@code ProblemDetail}.
 */
public class BantotalSoapFaultException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Tipo de fallo Bantotal. */
    public enum FaultType {
        /** Fallo técnico SOAP (SOAP-Fault, I/O, timeout, respuesta inesperada). HTTP 502. */
        TECHNICAL_SOAP,
        /** Rechazo funcional del Core (returnCode != 00). HTTP 422. */
        FUNCTIONAL_REJECTION
    }

    private final FaultType faultType;
    private final HttpStatus httpStatus;
    private final String correlationId;
    private final String transactionReference;
    private final String returnCode;

    public BantotalSoapFaultException(
            FaultType faultType,
            String message,
            String correlationId,
            String transactionReference,
            String returnCode,
            Throwable cause) {
        super(message, cause);
        this.faultType = faultType;
        this.httpStatus =
                faultType == FaultType.TECHNICAL_SOAP
                        ? HttpStatus.BAD_GATEWAY
                        : HttpStatus.UNPROCESSABLE_ENTITY;
        this.correlationId = correlationId;
        this.transactionReference = transactionReference;
        this.returnCode = returnCode;
    }

    public FaultType getFaultType() {
        return faultType;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getTransactionReference() {
        return transactionReference;
    }

    public String getReturnCode() {
        return returnCode;
    }

    /**
     * @return verdadero si es fallo técnico SOAP (502).
     */
    public boolean isTechnicalSoap() {
        return faultType == FaultType.TECHNICAL_SOAP;
    }

    /**
     * @return verdadero si es rechazo funcional del Core (422).
     */
    public boolean isFunctionalRejection() {
        return faultType == FaultType.FUNCTIONAL_REJECTION;
    }
}
