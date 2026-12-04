package com.corebridge.service;

import com.corebridge.api.BizagiTransactionRequest;
import com.corebridge.api.BizagiTransactionResponse;
import com.corebridge.domain.IntegrationAuditStatus;
import com.corebridge.soap.BantotalSoapClient;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionRequest;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import java.time.Instant;
import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;
import org.springframework.stereotype.Component;

/** Mapeador REST (Bizagi DTO) ↔ JAXB (Bantotal `ExecuteCoreTransaction*`). */
@Component
public class BizagiBantotalMapper {

    /**
     * Transforma DTO REST inbound a `ExecuteCoreTransactionRequest` (JAXB/XML).
     *
     * @param correlationId `X-Correlation-ID` propagado.
     * @param request DTO Bizagi validado.
     * @return petición JAXB Bantotal.
     */
    public ExecuteCoreTransactionRequest toSoapRequest(
            String correlationId, BizagiTransactionRequest request) {
        ExecuteCoreTransactionRequest soap = new ExecuteCoreTransactionRequest();
        soap.setCorrelationId(correlationId);
        soap.setTransactionReference(request.transactionReference());
        soap.setCustomerDocumentType(request.customerDocumentType());
        soap.setCustomerDocumentNumber(request.customerDocumentNumber());
        soap.setAccountNumber(request.accountNumber());
        soap.setOperationCode(request.operationCode());
        soap.setAmount(request.amount());
        soap.setCurrency(request.currency());
        soap.setValueDate(xmlDate(request));
        return soap;
    }

    /**
     * Transforma respuesta JAXB Bantotal a DTO `BizagiTransactionResponse`.
     *
     * @param correlationId `X-Correlation-ID` propagado.
     * @param transactionReference referencia.
     * @param soapResponse respuesta JAXB.
     * @return DTO outbound hacia Bizagi.
     */
    public BizagiTransactionResponse toResponse(
            String correlationId,
            String transactionReference,
            ExecuteCoreTransactionResponse soapResponse) {
        boolean approved = BantotalSoapClient.isApproved(soapResponse);
        String message =
                soapResponse.getReturnMessage() != null
                        ? soapResponse.getReturnMessage()
                        : (approved ? "Transacción aprobada" : "Transacción rechazada");
        return new BizagiTransactionResponse(
                correlationId,
                transactionReference,
                soapResponse.getCoreTransactionId(),
                approved
                        ? IntegrationAuditStatus.APPROVED.name()
                        : IntegrationAuditStatus.REJECTED.name(),
                soapResponse.getReturnCode(),
                message,
                Instant.now());
    }

    private XMLGregorianCalendar xmlDate(BizagiTransactionRequest request) {
        try {
            return DatatypeFactory.newInstance()
                    .newXMLGregorianCalendar(request.valueDate().toString());
        } catch (DatatypeConfigurationException ex) {
            throw new IllegalStateException("No se pudo construir XMLGregorianCalendar", ex);
        }
    }
}
