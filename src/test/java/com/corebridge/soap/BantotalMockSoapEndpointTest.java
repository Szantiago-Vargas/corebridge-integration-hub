package com.corebridge.soap;

import static org.assertj.core.api.Assertions.assertThat;

import com.corebridge.soap.bantotal.ExecuteCoreTransactionRequest;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Tests del endpoint SOAP simulado `BantotalMockSoapEndpoint`. */
class BantotalMockSoapEndpointTest {

    private final BantotalMockSoapEndpoint endpoint = new BantotalMockSoapEndpoint();

    private static ExecuteCoreTransactionRequest req(BigDecimal amount, String operationCode) {
        ExecuteCoreTransactionRequest r = new ExecuteCoreTransactionRequest();
        r.setCorrelationId("corr-1");
        r.setTransactionReference("ref-1");
        r.setCustomerDocumentType("CC");
        r.setCustomerDocumentNumber("123");
        r.setAccountNumber("ACC");
        r.setOperationCode(operationCode);
        r.setAmount(amount);
        r.setCurrency("COP");
        return r;
    }

    @Test
    void defaultReturnsApproved00() {
        ExecuteCoreTransactionResponse resp =
                endpoint.executeCoreTransaction(req(new BigDecimal("100.00"), "DEBIT"));
        assertThat(resp.getReturnCode()).isEqualTo("00");
        assertThat(resp.getCorrelationId()).isEqualTo("corr-1");
        assertThat(resp.getTransactionReference()).isEqualTo("ref-1");
        assertThat(resp.getCoreTransactionId()).isNotBlank();
        assertThat(resp.getProcessedTimestamp()).isNotNull();
    }

    @Test
    void amountAbove50000Returns51() {
        ExecuteCoreTransactionResponse resp =
                endpoint.executeCoreTransaction(req(new BigDecimal("50000.01"), "DEBIT"));
        assertThat(resp.getReturnCode()).isEqualTo("51");
    }

    @Test
    void rejectTestOperationCodeReturns51() {
        ExecuteCoreTransactionResponse resp =
                endpoint.executeCoreTransaction(req(new BigDecimal("1.00"), "REJECT_TEST"));
        assertThat(resp.getReturnCode()).isEqualTo("51");
    }
}
