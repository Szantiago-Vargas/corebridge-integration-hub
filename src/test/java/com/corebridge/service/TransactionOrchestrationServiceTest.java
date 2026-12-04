package com.corebridge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.corebridge.api.BizagiTransactionRequest;
import com.corebridge.api.BizagiTransactionResponse;
import com.corebridge.config.CorrelationContext;
import com.corebridge.domain.DuplicateTransactionException;
import com.corebridge.domain.IdempotencyService;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditService;
import com.corebridge.domain.IntegrationAuditStatus;
import com.corebridge.soap.BantotalSoapClient;
import com.corebridge.soap.BantotalSoapFaultException;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

/** Tests unitarios de {@link TransactionOrchestrationService}. */
@ExtendWith(MockitoExtension.class)
class TransactionOrchestrationServiceTest {

    @Mock private IdempotencyService idempotencyService;

    @Mock private IntegrationAuditService auditService;

    @Mock private IntegrationAuditLogRepository auditLogRepository;

    @Mock private BantotalSoapClient bantotalSoapClient;

    @Spy private BizagiBantotalMapper mapper = new BizagiBantotalMapper();

    @Spy private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks private TransactionOrchestrationService service;

    @AfterEach
    void clearCorrelation() {
        CorrelationContext.clear();
    }

    private static BizagiTransactionRequest request(String ref) {
        return new BizagiTransactionRequest(
                ref,
                "CC",
                "123",
                "ACC",
                "DEBIT",
                new BigDecimal("100.00"),
                "COP",
                LocalDate.of(2024, 1, 15));
    }

    @Test
    void approvedFlowPersistsReceivedAndApproved() {
        CorrelationContext.setCorrelationId("corr-1");
        ExecuteCoreTransactionResponse soap = new ExecuteCoreTransactionResponse();
        soap.setCorrelationId("corr-1");
        soap.setTransactionReference("ref-1");
        soap.setCoreTransactionId("CORE-1");
        soap.setReturnCode("00");
        soap.setReturnMessage("ok");
        when(bantotalSoapClient.executeCoreTransaction(any())).thenReturn(soap);

        BizagiTransactionResponse out = service.process(request("ref-1"));

        verify(idempotencyService).assertNotDuplicate("ref-1");
        verify(auditService)
                .recordInbound(
                        eq("corr-1"),
                        eq("ref-1"),
                        eq("BIZAGI"),
                        eq("BANTOTAL"),
                        eq("EXECUTE_CORE_TRANSACTION"),
                        any(),
                        anyString());
        verify(auditService)
                .recordOutbound(
                        eq("corr-1"),
                        eq("ref-1"),
                        eq("BANTOTAL"),
                        eq("BIZAGI"),
                        eq("EXECUTE_CORE_TRANSACTION"),
                        any(),
                        anyString(),
                        anyString(),
                        eq(IntegrationAuditStatus.APPROVED));
        assertThat(out.status()).isEqualTo("APPROVED");
        assertThat(out.returnCode()).isEqualTo("00");
        assertThat(out.coreTransactionId()).isEqualTo("CORE-1");
    }

    @Test
    void businessRejectionPersistsRejected() {
        ExecuteCoreTransactionResponse soap = new ExecuteCoreTransactionResponse();
        soap.setReturnCode("51");
        soap.setReturnMessage("Fondos insuficientes");
        when(bantotalSoapClient.executeCoreTransaction(any())).thenReturn(soap);

        BizagiTransactionResponse out = service.process(request("ref-2"));

        verify(auditService)
                .recordOutbound(
                        anyString(),
                        eq("ref-2"),
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        anyString(),
                        anyString(),
                        eq(IntegrationAuditStatus.REJECTED));
        assertThat(out.status()).isEqualTo("REJECTED");
        assertThat(out.returnCode()).isEqualTo("51");
    }

    @Test
    void technicalSoapFailurePersistsFailedAndPropagates() {
        when(bantotalSoapClient.executeCoreTransaction(any()))
                .thenThrow(
                        new BantotalSoapFaultException(
                                BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                                "SOAP fault",
                                "corr",
                                "ref-3",
                                null,
                                new RuntimeException("x")));

        assertThatThrownBy(() -> service.process(request("ref-3")))
                .isInstanceOf(BantotalSoapFaultException.class);

        verify(auditService)
                .recordFailure(
                        anyString(),
                        eq("ref-3"),
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        anyString(),
                        anyString());
    }

    @Test
    void duplicateTransactionRejected() {
        doThrow(new DuplicateTransactionException("ref-4"))
                .when(idempotencyService)
                .assertNotDuplicate("ref-4");

        assertThatThrownBy(() -> service.process(request("ref-4")))
                .isInstanceOf(DuplicateTransactionException.class);
    }

    @Test
    void findByTransactionReferenceDelegates() {
        IntegrationAuditLog log = new IntegrationAuditLog();
        when(auditLogRepository.findByTransactionReference("ref-9")).thenReturn(Optional.of(log));
        assertThat(service.findByTransactionReference("ref-9")).contains(log);
    }
}
