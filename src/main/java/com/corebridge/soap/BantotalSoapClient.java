package com.corebridge.soap;

import com.corebridge.soap.bantotal.ExecuteCoreTransactionRequest;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.ws.client.WebServiceFaultException;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;

/**
 * Cliente SOAP Bantotal.
 *
 * <p>Envía {@link ExecuteCoreTransactionRequest} al servicio SOAP Bantotal propagando {@code
 * correlationId}, captura {@link SoapFaultClientException} / {@link WebServiceIOException}, y mapea
 * los códigos de retorno bancarios: {@code 00} = aprobado ({@link #RETURN_CODE_APPROVED}); otros
 * códigos = rechazo de negocio (no excepción técnica; ver {@link #isApproved}). Los fallos técnicos
 * se relanzan como {@link BantotalSoapFaultException} {@code TECHNICAL_SOAP} (HTTP 502).
 */
@Service
public class BantotalSoapClient {

    /** Código de retorno bancario de aprobación. */
    public static final String RETURN_CODE_APPROVED = "00";

    /** Código de rechazo usado por el mock (fondos insuficientes) y casos de negocio. */
    public static final String RETURN_CODE_INSUFFICIENT_FUNDS = "51";

    private static final Logger log = LoggerFactory.getLogger(BantotalSoapClient.class);

    private final WebServiceTemplate webServiceTemplate;

    public BantotalSoapClient(WebServiceTemplate bantotalWebServiceTemplate) {
        this.webServiceTemplate = bantotalWebServiceTemplate;
    }

    /**
     * Envía una transacción core a Bantotal.
     *
     * @param request petición JAXB (con {@code correlationId} propagado).
     * @return respuesta JAXB de Bantotal (incluye {@code returnCode}; {@code 00}=aprobado).
     * @throws BantotalSoapFaultException {@code TECHNICAL_SOAP} (502) ante SOAP-Fault/IO/timeout o
     *     respuesta inesperada.
     */
    public ExecuteCoreTransactionResponse executeCoreTransaction(
            ExecuteCoreTransactionRequest request) {
        String correlationId = request.getCorrelationId();
        String transactionReference = request.getTransactionReference();
        try {
            Object result = webServiceTemplate.marshalSendAndReceive(request);
            if (result instanceof ExecuteCoreTransactionResponse response) {
                // Propagate correlation id defensively if Bantotal omits it.
                if (response.getCorrelationId() == null || response.getCorrelationId().isBlank()) {
                    response.setCorrelationId(correlationId);
                }
                // A SOAP-Fault or empty payload must never be silently treated as a business
                // rejection: a missing returnCode is a technical failure (502), not returnCode!=00.
                requireReturnCode(response, correlationId, transactionReference);
                return response;
            }
            throw new BantotalSoapFaultException(
                    BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                    "Respuesta SOAP inesperada de Bantotal: "
                            + (result == null ? "null" : result.getClass().getName()),
                    correlationId,
                    transactionReference,
                    null,
                    null);
        } catch (SoapFaultClientException ex) {
            log.warn("SOAP fault Bantotal corr={} ref={}", correlationId, transactionReference, ex);
            throw new BantotalSoapFaultException(
                    BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                    "SOAP fault de Bantotal: " + ex.getMessage(),
                    correlationId,
                    transactionReference,
                    null,
                    ex);
        } catch (WebServiceFaultException ex) {
            // Spring WS wraps any SOAP-Fault message via FaultMessageResolver; treat as technical.
            log.warn("SOAP fault Bantotal corr={} ref={}", correlationId, transactionReference, ex);
            throw new BantotalSoapFaultException(
                    BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                    "SOAP fault de Bantotal: " + ex.getMessage(),
                    correlationId,
                    transactionReference,
                    null,
                    ex);
        } catch (WebServiceIOException ex) {
            log.warn(
                    "SOAP IO error Bantotal corr={} ref={}",
                    correlationId,
                    transactionReference,
                    ex);
            throw new BantotalSoapFaultException(
                    BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                    "Error de E/S SOAP con Bantotal (timeout/conexión): " + ex.getMessage(),
                    correlationId,
                    transactionReference,
                    null,
                    ex);
        } catch (BantotalSoapFaultException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BantotalSoapFaultException(
                    BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                    "Error técnico SOAP con Bantotal: " + ex.getMessage(),
                    correlationId,
                    transactionReference,
                    null,
                    ex);
        }
    }

    /**
     * Verifica que la respuesta trae {@code returnCode}; sin código (SOAP-Fault convertido en
     * respuesta vacía o payload incompleto) es fallo técnico, no rechazo de negocio.
     *
     * @param response respuesta JAXB no nula.
     * @param correlationId correlationId propagado.
     * @param transactionReference referencia de la transacción.
     * @throws BantotalSoapFaultException {@code TECHNICAL_SOAP} si {@code returnCode} es nulo o
     *     vacío.
     */
    private static void requireReturnCode(
            ExecuteCoreTransactionResponse response,
            String correlationId,
            String transactionReference) {
        if (response.getReturnCode() == null || response.getReturnCode().isBlank()) {
            throw new BantotalSoapFaultException(
                    BantotalSoapFaultException.FaultType.TECHNICAL_SOAP,
                    "Respuesta SOAP de Bantotal sin returnCode (posible SOAP-Fault/payload vacío)",
                    correlationId,
                    transactionReference,
                    null,
                    null);
        }
    }

    /**
     * @return verdadero si {@code returnCode} es {@code 00} (aprobado).
     */
    public static boolean isApproved(ExecuteCoreTransactionResponse response) {
        return response != null && RETURN_CODE_APPROVED.equals(response.getReturnCode());
    }

    /**
     * @return verdadero si hay respuesta y el {@code returnCode} NO es {@code 00} (rechazo
     *     negocio).
     */
    public static boolean isBusinessRejection(ExecuteCoreTransactionResponse response) {
        return response != null && !RETURN_CODE_APPROVED.equals(response.getReturnCode());
    }
}
