package com.corebridge.soap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditLogRepository;
import com.corebridge.domain.IntegrationAuditStatus;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integración SOAP Bantotal con `MockWebServer` (OkHttp) + Testcontainers PostgreSQL.
 *
 * <p>Simula respuestas SOAP XML válidas (`returnCode=00`), rechazo de negocio (`returnCode=51`
 * fondos insuficientes), `SOAP-FAULT` 500 y timeouts; verifica que todos los estados queden
 * auditados en PostgreSQL (`integration_audit_log`).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class BantotalSoapIntegrationTest {

    private static final String API_KEY = "dev-local-api-key";
    private static final String NS = BantotalSoapConfig.NAMESPACE_URI;

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static MockWebServer mockWebServer;

    @Autowired private MockMvc mockMvc;

    @Autowired private IntegrationAuditLogRepository auditRepository;

    @BeforeAll
    static void startMockWebServer() throws IOException {
        mockWebServer = new MockWebServer();
        mockWebServer.start();
    }

    @AfterAll
    static void stopMockWebServer() throws IOException {
        if (mockWebServer != null) {
            mockWebServer.shutdown();
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        r.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        r.add("spring.datasource.hikari.connection-init-sql", () -> "SET TIME ZONE 'UTC'");
        r.add("bantotal.soap.url", () -> mockWebServer.url("/ws/bantotal").toString());
        r.add("bantotal.soap.connect-timeout-ms", () -> "1000");
        r.add("bantotal.soap.read-timeout-ms", () -> "500");
    }

    private static String soapResponse(String returnCode, String returnMessage, String ref) {
        return """
                <SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/">
                  <SOAP-ENV:Body>
                    <ns2:ExecuteCoreTransactionResponse xmlns:ns2="%s">
                      <ns2:correlationId>corr-1</ns2:correlationId>
                      <ns2:transactionReference>%s</ns2:transactionReference>
                      <ns2:coreTransactionId>CORE-1</ns2:coreTransactionId>
                      <ns2:returnCode>%s</ns2:returnCode>
                      <ns2:returnMessage>%s</ns2:returnMessage>
                      <ns2:processedTimestamp>2024-01-15T10:00:00Z</ns2:processedTimestamp>
                    </ns2:ExecuteCoreTransactionResponse>
                  </SOAP-ENV:Body>
                </SOAP-ENV:Envelope>
                """
                .formatted(NS, ref, returnCode, returnMessage);
    }

    private static MockResponse soap(String body) {
        return new MockResponse()
                .setHeader("Content-Type", "text/xml; charset=utf-8")
                .setBody(body);
    }

    private static String json(String ref, String amount, String operationCode) {
        return """
                {
                  "transactionReference": "%s",
                  "customerDocumentType": "CC",
                  "customerDocumentNumber": "123456789",
                  "accountNumber": "ACC-001",
                  "operationCode": "%s",
                  "amount": %s,
                  "currency": "COP",
                  "valueDate": "2024-01-15"
                }
                """
                .formatted(ref, operationCode, amount);
    }

    @Test
    void validSoapReturnCode00ApprovedAuditedInPostgres() throws Exception {
        mockWebServer.enqueue(soap(soapResponse("00", "ok", "ref-ok")));

        mockMvc.perform(
                        post("/api/v1/integrations/bantotal/transactions")
                                .header("X-API-Key", API_KEY)
                                .header("X-Correlation-ID", "corr-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json("ref-ok", "100.00", "DEBIT")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.returnCode").value("00"))
                .andExpect(jsonPath("$.coreTransactionId").value("CORE-1"))
                .andExpect(jsonPath("$.correlationId").value("corr-1"));

        Optional<IntegrationAuditLog> log = auditRepository.findByTransactionReference("ref-ok");
        assertThat(log).isPresent();
        assertThat(log.get().getStatus()).isEqualTo(IntegrationAuditStatus.APPROVED);
        assertThat(log.get().getAmount()).isEqualByComparingTo("100.00");
        assertThat(log.get().getCorrelationId()).isEqualTo("corr-1");
        assertThat(log.get().getResponsePayload()).isNotNull();
        assertThat(log.get().getRequestPayload()).isNotNull();
    }

    @Test
    void businessRejectionReturnCode51RejectedAuditedInPostgres() throws Exception {
        mockWebServer.enqueue(soap(soapResponse("51", "Fondos insuficientes", "ref-rej")));

        mockMvc.perform(
                        post("/api/v1/integrations/bantotal/transactions")
                                .header("X-API-Key", API_KEY)
                                .header("X-Correlation-ID", "corr-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json("ref-rej", "100.00", "DEBIT")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.returnCode").value("51"));

        Optional<IntegrationAuditLog> log = auditRepository.findByTransactionReference("ref-rej");
        assertThat(log).isPresent();
        assertThat(log.get().getStatus()).isEqualTo(IntegrationAuditStatus.REJECTED);
    }

    @Test
    void soapFault500FailedAuditedInPostgresAnd502() throws Exception {
        String fault =
                """
                <SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/">
                  <SOAP-ENV:Body>
                    <SOAP-ENV:Fault>
                      <faultcode>SOAP-ENV:Server</faultcode>
                      <faultstring>Core indisponible</faultstring>
                    </SOAP-ENV:Fault>
                  </SOAP-ENV:Body>
                </SOAP-ENV:Envelope>
                """;
        mockWebServer.enqueue(
                new MockResponse()
                        .setResponseCode(500)
                        .setHeader("Content-Type", "text/xml")
                        .setBody(fault));

        mockMvc.perform(
                        post("/api/v1/integrations/bantotal/transactions")
                                .header("X-API-Key", API_KEY)
                                .header("X-Correlation-ID", "corr-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json("ref-fault", "100.00", "DEBIT")))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.faultType").value("TECHNICAL_SOAP"))
                .andExpect(jsonPath("$.correlationId").exists());

        Optional<IntegrationAuditLog> log = auditRepository.findByTransactionReference("ref-fault");
        assertThat(log).isPresent();
        assertThat(log.get().getStatus()).isEqualTo(IntegrationAuditStatus.FAILED);
        assertThat(log.get().getErrorMessage()).isNotNull();
    }

    @Test
    void timeoutFailedAuditedInPostgresAnd502() throws Exception {
        mockWebServer.enqueue(
                soap(soapResponse("00", "ok", "ref-timeout")).setBodyDelay(3, TimeUnit.SECONDS));

        mockMvc.perform(
                        post("/api/v1/integrations/bantotal/transactions")
                                .header("X-API-Key", API_KEY)
                                .header("X-Correlation-ID", "corr-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json("ref-timeout", "100.00", "DEBIT")))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.faultType").value("TECHNICAL_SOAP"));

        Optional<IntegrationAuditLog> log =
                auditRepository.findByTransactionReference("ref-timeout");
        assertThat(log).isPresent();
        assertThat(log.get().getStatus()).isEqualTo(IntegrationAuditStatus.FAILED);
    }

    @Test
    void getTransactionByReference() throws Exception {
        mockWebServer.enqueue(soap(soapResponse("00", "ok", "ref-get")));
        mockMvc.perform(
                        post("/api/v1/integrations/bantotal/transactions")
                                .header("X-API-Key", API_KEY)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json("ref-get", "100.00", "DEBIT")))
                .andExpect(status().isAccepted());

        mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                        "/api/v1/integrations/transactions/ref-get")
                                .header("X-API-Key", API_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionReference").value("ref-get"))
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void mockBantotalEndpointIsReachable() {
        // No se encola respuesta: cada test es autocontenido y no contamina la cola FIFO
        // compartida de MockWebServer (que reordenaría respuestas de otros tests).
        assertThat(mockWebServer.getPort()).isPositive();
    }
}
