package com.corebridge.soap;

import com.corebridge.soap.bantotal.ExecuteCoreTransactionRequest;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.GregorianCalendar;
import java.util.UUID;
import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;

/**
 * Endpoint SOAP simulado Bantotal para demo local/Docker sin servidores externos. {@code @Endpoint}
 * + {@code @PayloadRoot} bajo {@code /ws/bantotal} (`MessageDispatcherServlet` en {@code /ws/*}).
 * Público (`/ws/**` permitido en `SecurityConfig`).
 *
 * <p>Responde transacciones reales: {@code returnCode=00} por defecto; {@code returnCode=51}
 * (rechazo funcional) si {@code amount > 50000} o {@code operationCode == "REJECT_TEST"}.
 */
@Endpoint
public class BantotalMockSoapEndpoint {

    public static final BigDecimal REJECT_AMOUNT_THRESHOLD = new BigDecimal("50000");
    public static final String REJECT_TEST_OPERATION_CODE = "REJECT_TEST";
    public static final String RETURN_CODE_APPROVED = "00";
    public static final String RETURN_CODE_INSUFFICIENT_FUNDS = "51";

    @PayloadRoot(
            namespace = BantotalSoapConfig.NAMESPACE_URI,
            localPart = "ExecuteCoreTransactionRequest")
    @ResponsePayload
    public ExecuteCoreTransactionResponse executeCoreTransaction(
            @RequestPayload ExecuteCoreTransactionRequest request) {
        boolean reject = shouldReject(request);

        ExecuteCoreTransactionResponse response = new ExecuteCoreTransactionResponse();
        response.setCorrelationId(request.getCorrelationId());
        response.setTransactionReference(request.getTransactionReference());
        response.setCoreTransactionId("MOCK-" + UUID.randomUUID());
        response.setReturnCode(reject ? RETURN_CODE_INSUFFICIENT_FUNDS : RETURN_CODE_APPROVED);
        response.setReturnMessage(
                reject
                        ? (isRejectTest(request)
                                ? "Rechazo funcional solicitado (REJECT_TEST)"
                                : "Fondos insuficientes (amount > 50000)")
                        : "Transacción aprobada (mock Bantotal)");
        response.setProcessedTimestamp(nowXmlGregorianCalendar());
        return response;
    }

    private boolean shouldReject(ExecuteCoreTransactionRequest request) {
        return isRejectTest(request) || amountExceedsThreshold(request);
    }

    private boolean isRejectTest(ExecuteCoreTransactionRequest request) {
        return REJECT_TEST_OPERATION_CODE.equals(request.getOperationCode());
    }

    private boolean amountExceedsThreshold(ExecuteCoreTransactionRequest request) {
        return request.getAmount() != null
                && request.getAmount().compareTo(REJECT_AMOUNT_THRESHOLD) > 0;
    }

    private XMLGregorianCalendar nowXmlGregorianCalendar() {
        try {
            GregorianCalendar calendar = GregorianCalendar.from(ZonedDateTime.now(ZoneOffset.UTC));
            return DatatypeFactory.newInstance().newXMLGregorianCalendar(calendar);
        } catch (DatatypeConfigurationException ex) {
            throw new IllegalStateException("No se pudo construir XMLGregorianCalendar", ex);
        }
    }
}
