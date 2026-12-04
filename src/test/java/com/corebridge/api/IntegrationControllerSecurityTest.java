package com.corebridge.api;

import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.corebridge.config.ApiKeyAuthFilter;
import com.corebridge.config.CorrelationContext;
import com.corebridge.config.CorrelationIdFilter;
import com.corebridge.config.GlobalExceptionHandler;
import com.corebridge.config.SecurityConfig;
import com.corebridge.domain.DuplicateTransactionException;
import com.corebridge.domain.IdempotencyService;
import com.corebridge.domain.IntegrationAuditLog;
import com.corebridge.domain.IntegrationAuditService;
import com.corebridge.service.TransactionOrchestrationService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Tests slice Spring MVC + Spring Security: autenticación API-key, eco de correlación, RFC 7807.
 */
@WebMvcTest(IntegrationController.class)
@Import({
    SecurityConfig.class,
    CorrelationIdFilter.class,
    ApiKeyAuthFilter.class,
    GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class IntegrationControllerSecurityTest {

    private static final String API_KEY = "dev-local-api-key";

    private static final String VALID_BODY =
            """
            {
              "correlationId": "corr-1",
              "transactionReference": "ref-1",
              "sourceSystem": "BIZAGI",
              "targetSystem": "BANTOTAL",
              "operationType": "EXECUTE_CORE_TRANSACTION",
              "amount": 100.00,
              "requestPayload": "{}"
            }
            """;

    @Autowired private MockMvc mockMvc;

    @MockBean private IdempotencyService idempotencyService;

    @MockBean private IntegrationAuditService auditService;

    @MockBean private TransactionOrchestrationService orchestrationService;

    @Test
    void requestWithoutApiKeyReturns401() throws Exception {
        mockMvc.perform(
                        post("/api/v1/transactions")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.correlationId", notNullValue()))
                .andExpect(jsonPath("$.timestamp", notNullValue()))
                .andExpect(header().exists(CorrelationContext.CORRELATION_ID_HEADER));
    }

    @Test
    void requestWithInvalidApiKeyReturns401() throws Exception {
        mockMvc.perform(
                        post("/api/v1/transactions")
                                .header(ApiKeyAuthFilter.API_KEY_HEADER, "wrong-key")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validApiKeyAcceptsAndEchoesProvidedCorrelationId() throws Exception {
        stubSuccessfulInbound();

        mockMvc.perform(
                        post("/api/v1/transactions")
                                .header(ApiKeyAuthFilter.API_KEY_HEADER, API_KEY)
                                .header(CorrelationContext.CORRELATION_ID_HEADER, "corr-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().string(CorrelationContext.CORRELATION_ID_HEADER, "corr-1"));
    }

    @Test
    void validApiKeyGeneratesCorrelationIdWhenMissing() throws Exception {
        stubSuccessfulInbound();

        mockMvc.perform(
                        post("/api/v1/transactions")
                                .header(ApiKeyAuthFilter.API_KEY_HEADER, API_KEY)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().exists(CorrelationContext.CORRELATION_ID_HEADER))
                .andExpect(
                        header().string(CorrelationContext.CORRELATION_ID_HEADER, notNullValue()));
    }

    @Test
    void duplicateTransactionReferenceReturns409ProblemDetail() throws Exception {
        willThrow(new DuplicateTransactionException("ref-1"))
                .given(idempotencyService)
                .assertNotDuplicate(anyString());

        mockMvc.perform(
                        post("/api/v1/transactions")
                                .header(ApiKeyAuthFilter.API_KEY_HEADER, API_KEY)
                                .header(CorrelationContext.CORRELATION_ID_HEADER, "corr-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.transactionReference").value("ref-1"))
                .andExpect(jsonPath("$.correlationId").value("corr-1"))
                .andExpect(jsonPath("$.timestamp", notNullValue()))
                .andExpect(header().string(CorrelationContext.CORRELATION_ID_HEADER, "corr-1"));
    }

    @Test
    void validationErrorReturns400ProblemDetail() throws Exception {
        String invalid =
                """
                {
                  "correlationId": "corr-1",
                  "sourceSystem": "BIZAGI",
                  "targetSystem": "BANTOTAL",
                  "operationType": "EXECUTE_CORE_TRANSACTION",
                  "amount": 100.00
                }
                """;

        mockMvc.perform(
                        post("/api/v1/transactions")
                                .header(ApiKeyAuthFilter.API_KEY_HEADER, API_KEY)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalid))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors", notNullValue()))
                .andExpect(jsonPath("$.correlationId", notNullValue()))
                .andExpect(jsonPath("$.timestamp", notNullValue()));
    }

    @Test
    void actuatorHealthIsPublicWithoutApiKey() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(
                        result ->
                                org.assertj.core.api.Assertions.assertThat(
                                                result.getResponse().getStatus())
                                        .isNotEqualTo(401));
    }

    @Test
    void swaggerUiIsPublicWithoutApiKey() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(
                        result ->
                                org.assertj.core.api.Assertions.assertThat(
                                                result.getResponse().getStatus())
                                        .isNotEqualTo(401));
    }

    @Test
    void apiDocsArePublicWithoutApiKey() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(
                        result ->
                                org.assertj.core.api.Assertions.assertThat(
                                                result.getResponse().getStatus())
                                        .isNotEqualTo(401));
    }

    private void stubSuccessfulInbound() {
        IntegrationAuditLog saved = new IntegrationAuditLog();
        saved.setId(UUID.randomUUID());
        saved.setTransactionReference("ref-1");
        saved.setCorrelationId("corr-1");
        given(auditService.recordInbound(any(), any(), any(), any(), any(), any(), any()))
                .willReturn(saved);
    }
}
