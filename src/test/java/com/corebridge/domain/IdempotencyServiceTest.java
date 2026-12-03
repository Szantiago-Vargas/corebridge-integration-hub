package com.corebridge.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Tests unitarios de {@link IdempotencyService}. */
@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock private IntegrationAuditLogRepository repository;

    @InjectMocks private IdempotencyService service;

    @Test
    void noExistingTransactionIsNotDuplicate() {
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.empty());

        assertThat(service.isDuplicate("ref-1")).isFalse();
        assertThat(service.findDuplicate("ref-1")).isEmpty();
        assertThat(service.findExisting("ref-1")).isEmpty();
        assertThatCode(() -> service.assertNotDuplicate("ref-1")).doesNotThrowAnyException();
    }

    @Test
    void existingApprovedIsDuplicate() {
        IntegrationAuditLog existing = existing("ref-1", IntegrationAuditStatus.APPROVED);
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.of(existing));

        assertThat(service.isDuplicate("ref-1")).isTrue();
        assertThat(service.findDuplicate("ref-1")).contains(existing);
        assertThat(service.checkDuplicate("ref-1")).contains(existing);
        assertThatThrownBy(() -> service.assertNotDuplicate("ref-1"))
                .isInstanceOf(DuplicateTransactionException.class)
                .hasMessageContaining("ref-1");
    }

    @Test
    void existingReceivedIsDuplicate() {
        IntegrationAuditLog existing = existing("ref-1", IntegrationAuditStatus.RECEIVED);
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.of(existing));

        assertThat(service.isDuplicate("ref-1")).isTrue();
        assertThatThrownBy(() -> service.assertNotDuplicate("ref-1"))
                .isInstanceOf(DuplicateTransactionException.class);
    }

    @Test
    void existingRejectedIsNotDuplicate() {
        IntegrationAuditLog existing = existing("ref-1", IntegrationAuditStatus.REJECTED);
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.of(existing));

        assertThat(service.isDuplicate("ref-1")).isFalse();
        assertThat(service.findDuplicate("ref-1")).isEmpty();
        assertThatCode(() -> service.assertNotDuplicate("ref-1")).doesNotThrowAnyException();
    }

    @Test
    void existingFailedIsNotDuplicate() {
        IntegrationAuditLog existing = existing("ref-1", IntegrationAuditStatus.FAILED);
        when(repository.findByTransactionReference("ref-1")).thenReturn(Optional.of(existing));

        assertThat(service.isDuplicate("ref-1")).isFalse();
        assertThat(service.findExisting("ref-1")).contains(existing);
    }

    @Test
    void duplicateExceptionCarriesTransactionReference() {
        DuplicateTransactionException ex = new DuplicateTransactionException("ref-xyz");
        assertThat(ex.getTransactionReference()).isEqualTo("ref-xyz");
    }

    private static IntegrationAuditLog existing(String reference, IntegrationAuditStatus status) {
        IntegrationAuditLog log = new IntegrationAuditLog();
        log.setTransactionReference(reference);
        log.setStatus(status);
        return log;
    }
}
