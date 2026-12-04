package com.corebridge.config;

import com.corebridge.domain.DuplicateTransactionException;
import com.corebridge.soap.BantotalSoapFaultException;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * {@code @RestControllerAdvice} que produce JSON RFC 7807 {@link ProblemDetail} estándar. Cada body
 * incluye {@code correlationId} (de {@link CorrelationContext}) y un {@code timestamp} ISO-8601.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Fallo de validación de bean (p. ej. {@code @Valid @RequestBody}) → 400. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex) {
        List<String> errors =
                ex.getBindingResult().getFieldErrors().stream()
                        .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                        .toList();
        ProblemDetail problem =
                base(HttpStatus.BAD_REQUEST, "Validation failed", "Request validation failed");
        problem.setProperty("errors", errors);
        return respond(problem);
    }

    /** Violación de restricción Jakarta → 400. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(
            ConstraintViolationException ex) {
        ProblemDetail problem = base(HttpStatus.BAD_REQUEST, "Validation failed", ex.getMessage());
        return respond(problem);
    }

    /** Body de request malformado/no legible → 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleNotReadable(HttpMessageNotReadableException ex) {
        ProblemDetail problem =
                base(
                        HttpStatus.BAD_REQUEST,
                        "Malformed request",
                        "Request body is missing or unreadable");
        return respond(problem);
    }

    /** Acceso no autorizado → 401. */
    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public ResponseEntity<ProblemDetail> handleUnauthorized(Exception ex) {
        ProblemDetail problem =
                base(HttpStatus.UNAUTHORIZED, "Unauthorized", "Authentication required");
        return respond(problem);
    }

    /** Referencia de transacción duplicada → 409 Conflict. */
    @ExceptionHandler(DuplicateTransactionException.class)
    public ResponseEntity<ProblemDetail> handleDuplicate(DuplicateTransactionException ex) {
        ProblemDetail problem = base(HttpStatus.CONFLICT, "Conflict", ex.getMessage());
        problem.setProperty("transactionReference", ex.getTransactionReference());
        return respond(problem);
    }

    /**
     * Fallo de integración Bantotal. `TECHNICAL_SOAP` → 502 Bad Gateway; `FUNCTIONAL_REJECTION` →
     * 422 Unprocessable Entity. `ProblemDetail` con `correlationId`, `transactionReference`,
     * `returnCode`, `faultType`.
     */
    @ExceptionHandler(BantotalSoapFaultException.class)
    public ResponseEntity<ProblemDetail> handleBantotalSoapFault(BantotalSoapFaultException ex) {
        org.springframework.http.HttpStatus status = ex.getHttpStatus();
        String title = ex.isTechnicalSoap() ? "Bad Gateway" : "Unprocessable Entity";
        String detail =
                ex.isTechnicalSoap()
                        ? "Fallo técnico SOAP con Bantotal: " + ex.getMessage()
                        : "Rechazo funcional del Core Bantotal: " + ex.getMessage();
        ProblemDetail problem = base(status, title, detail);
        problem.setProperty("faultType", ex.getFaultType().name());
        if (ex.getCorrelationId() != null) {
            problem.setProperty("correlationId", ex.getCorrelationId());
        }
        if (ex.getTransactionReference() != null) {
            problem.setProperty("transactionReference", ex.getTransactionReference());
        }
        if (ex.getReturnCode() != null) {
            problem.setProperty("returnCode", ex.getReturnCode());
        }
        return respond(problem);
    }

    /** Fallo inesperado → 500. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        ProblemDetail problem =
                base(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Internal Server Error",
                        "An unexpected error occurred");
        return respond(problem);
    }

    private ProblemDetail base(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("about:blank"));
        problem.setTitle(title);
        return problem;
    }

    private ResponseEntity<ProblemDetail> respond(ProblemDetail problem) {
        String correlationId =
                CorrelationContext.getCorrelationId().orElse(UUID.randomUUID().toString());
        problem.setProperty("correlationId", correlationId);
        problem.setProperty("timestamp", Instant.now().toString());
        return ResponseEntity.status(problem.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
