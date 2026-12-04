package com.corebridge.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.corebridge.api.BizagiTransactionRequest;
import com.corebridge.api.BizagiTransactionResponse;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionRequest;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Tests unitarios del mapeador REST (Bizagi) ↔ JAXB (Bantotal). */
class BizagiBantotalMapperTest {

    private final BizagiBantotalMapper mapper = new BizagiBantotalMapper();

    @Test
    void mapsRestDtoToJaxbRequest() {
        BizagiTransactionRequest req =
                new BizagiTransactionRequest(
                        "ref-1",
                        "CC",
                        "123456789",
                        "ACC-001",
                        "DEBIT",
                        new BigDecimal("100.50"),
                        "COP",
                        LocalDate.of(2024, 1, 15));

        ExecuteCoreTransactionRequest soap = mapper.toSoapRequest("corr-1", req);

        assertThat(soap.getCorrelationId()).isEqualTo("corr-1");
        assertThat(soap.getTransactionReference()).isEqualTo("ref-1");
        assertThat(soap.getCustomerDocumentType()).isEqualTo("CC");
        assertThat(soap.getCustomerDocumentNumber()).isEqualTo("123456789");
        assertThat(soap.getAccountNumber()).isEqualTo("ACC-001");
        assertThat(soap.getOperationCode()).isEqualTo("DEBIT");
        assertThat(soap.getAmount()).isEqualByComparingTo("100.50");
        assertThat(soap.getCurrency()).isEqualTo("COP");
        assertThat(soap.getValueDate()).isNotNull();
        assertThat(soap.getValueDate().toString()).isEqualTo("2024-01-15");
    }

    @Test
    void mapsJaxbApprovedResponseToDto() {
        ExecuteCoreTransactionResponse resp = new ExecuteCoreTransactionResponse();
        resp.setCorrelationId("corr-1");
        resp.setTransactionReference("ref-1");
        resp.setCoreTransactionId("CORE-9");
        resp.setReturnCode("00");
        resp.setReturnMessage("ok");

        BizagiTransactionResponse out = mapper.toResponse("corr-1", "ref-1", resp);

        assertThat(out.status()).isEqualTo("APPROVED");
        assertThat(out.returnCode()).isEqualTo("00");
        assertThat(out.coreTransactionId()).isEqualTo("CORE-9");
        assertThat(out.correlationId()).isEqualTo("corr-1");
        assertThat(out.message()).isEqualTo("ok");
        assertThat(out.processedAt()).isNotNull();
    }

    @Test
    void mapsJaxbRejectedResponseToDto() {
        ExecuteCoreTransactionResponse resp = new ExecuteCoreTransactionResponse();
        resp.setReturnCode("51");
        resp.setReturnMessage("Fondos insuficientes");

        BizagiTransactionResponse out = mapper.toResponse("c", "r", resp);

        assertThat(out.status()).isEqualTo("REJECTED");
        assertThat(out.returnCode()).isEqualTo("51");
        assertThat(out.message()).isEqualTo("Fondos insuficientes");
    }
}
