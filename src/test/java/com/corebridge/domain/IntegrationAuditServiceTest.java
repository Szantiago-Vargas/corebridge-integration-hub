package com.corebridge.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tests unitarios de {@link IntegrationAuditService}, incluida verificación {@code REQUIRES_NEW}.
 */
@ExtendWith(MockitoExtension.class)
class IntegrationAuditServiceTest {

    @Mock private IntegrationAuditLogRepository repository;

    @InjectMocks private IntegrationAuditService service;

    @Test
    void recordInboundPersistsReceived() {
        when(repository.save(any(IntegrationAuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        IntegrationAuditLog saved =
                service.recordInbound(
                        "corr-1",
                        "ref-1",
                        "BIZAGI",
                        "BANTOTAL",
                        "EXECUTE_CORE_TRANSACTION",
                        new BigDecimal("100.00"),
                        "{}");

        assertThat(saved.getStatus()).isEqualTo(IntegrationAuditStatus.RECEIVED);
        assertThat(saved.getCorrelationId()).isEqualTo("corr-1");
        assertThat(saved.getTransactionReference()).isEqualTo("ref-1");
        assertThat(saved.getAmount()).isEqualByComparingTo("100.00");
        verify(repository).save(any(IntegrationAuditLog.class));
    }

    @Test
    void recordOutboundUpdatesExistingRow() {
        IntegrationAuditLog existing = new IntegrationAuditLog();
        existing.setTransactionReference("ref-1");
        existing.setStatus(IntegrationAuditStatus.RECEIVED);
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.of(existing));
        when(repository.save(any(IntegrationAuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        IntegrationAuditLog saved =
                service.recordOutbound(
                        "corr-1",
                        "ref-1",
                        "COREBRIDGE",
                        "BANTOTAL",
                        "EXECUTE_CORE_TRANSACTION",
                        new BigDecimal("100.00"),
                        "{}",
                        "<ok/>",
                        IntegrationAuditStatus.APPROVED);

        assertThat(saved.getStatus()).isEqualTo(IntegrationAuditStatus.APPROVED);
        assertThat(saved.getResponsePayload()).isEqualTo("<ok/>");
    }

    @Test
    void recordFailurePersistsFailedInNewTransaction() {
        when(repository.findByTransactionReference(anyString())).thenReturn(Optional.empty());
        when(repository.save(any(IntegrationAuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        IntegrationAuditLog saved =
                service.recordFailure(
                        "corr-1",
                        "ref-1",
                        "COREBRIDGE",
                        "BANTOTAL",
                        "EXECUTE_CORE_TRANSACTION",
                        new BigDecimal("100.00"),
                        "{}",
                        "SOAP fault");

        assertThat(saved.getStatus()).isEqualTo(IntegrationAuditStatus.FAILED);
        assertThat(saved.getErrorMessage()).isEqualTo("SOAP fault");
    }

    @Test
    void recordFailureMarksExistingFailed() {
        IntegrationAuditLog existing = new IntegrationAuditLog();
        existing.setTransactionReference("ref-1");
        existing.setStatus(IntegrationAuditStatus.RECEIVED);
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.of(existing));
        when(repository.save(any(IntegrationAuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        IntegrationAuditLog saved =
                service.recordFailure(
                        "corr-1", "ref-1", "COREBRIDGE", "BANTOTAL", "OP", null, "{}", "boom");

        assertThat(saved.getStatus()).isEqualTo(IntegrationAuditStatus.FAILED);
        assertThat(saved.getErrorMessage()).isEqualTo("boom");
    }

    @Test
    void recordInboundPropagatesRepositoryRuntimeException() {
        when(repository.save(any(IntegrationAuditLog.class)))
                .thenThrow(new RuntimeException("boom"));

        assertThatThrownBy(
                        () -> service.recordInbound("c", "r", "s", "t", "op", BigDecimal.ONE, "{}"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("boom");
    }

    @Test
    void recordFailurePropagatesRepositoryRuntimeExceptionButUsesRequiresNew() {
        when(repository.findByTransactionReference(anyString())).thenReturn(Optional.empty());
        when(repository.save(any(IntegrationAuditLog.class)))
                .thenThrow(new RuntimeException("audit-write-failed"));

        assertThatThrownBy(
                        () ->
                                service.recordFailure(
                                        "c", "r", "s", "t", "op", BigDecimal.ONE, "{}", "err"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("audit-write-failed");
    }

    // --- REQUIRES_NEW verification (audit must never roll back with the caller) ---

    @Test
    void recordInboundUsesRequiresNew() throws NoSuchMethodException {
        assertRequiresNew(
                IntegrationAuditService.class.getMethod(
                        "recordInbound",
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        BigDecimal.class,
                        String.class));
    }

    @Test
    void recordOutboundUsesRequiresNew() throws NoSuchMethodException {
        assertRequiresNew(
                IntegrationAuditService.class.getMethod(
                        "recordOutbound",
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        BigDecimal.class,
                        String.class,
                        String.class,
                        IntegrationAuditStatus.class));
    }

    @Test
    void recordFailureUsesRequiresNew() throws NoSuchMethodException {
        assertRequiresNew(
                IntegrationAuditService.class.getMethod(
                        "recordFailure",
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        String.class,
                        BigDecimal.class,
                        String.class,
                        String.class));
    }

    private static void assertRequiresNew(java.lang.reflect.Method method) {
        Transactional tx = method.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }
}
