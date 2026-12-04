package com.corebridge.soap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.corebridge.soap.bantotal.ExecuteCoreTransactionRequest;
import com.corebridge.soap.bantotal.ExecuteCoreTransactionResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ws.client.WebServiceFaultException;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.SoapMessage;
import org.springframework.ws.soap.client.SoapFaultClientException;

/** Tests unitarios de {@link BantotalSoapClient}: mapeo de fallos SOAP técnicos vs rechazo. */
@ExtendWith(MockitoExtension.class)
class BantotalSoapClientTest {

    @Mock private WebServiceTemplate webServiceTemplate;

    private BantotalSoapClient client;

    @BeforeEach
    void setUp() {
        client = new BantotalSoapClient(webServiceTemplate);
    }

    private static ExecuteCoreTransactionRequest request() {
        ExecuteCoreTransactionRequest request = new ExecuteCoreTransactionRequest();
        request.setCorrelationId("corr-1");
        request.setTransactionReference("ref-1");
        return request;
    }

    @Test
    void approvedReturnCode00IsMapped() {
        ExecuteCoreTransactionResponse response = new ExecuteCoreTransactionResponse();
        response.setReturnCode("00");
        when(webServiceTemplate.marshalSendAndReceive(any())).thenReturn(response);

        ExecuteCoreTransactionResponse out = client.executeCoreTransaction(request());

        assertThat(BantotalSoapClient.isApproved(out)).isTrue();
        // correlationId se propaga si Bantotal lo omite.
        assertThat(out.getCorrelationId()).isEqualTo("corr-1");
    }

    @Test
    void businessRejectionReturnCode51IsNotTechnicalFailure() {
        ExecuteCoreTransactionResponse response = new ExecuteCoreTransactionResponse();
        response.setReturnCode("51");
        when(webServiceTemplate.marshalSendAndReceive(any())).thenReturn(response);

        ExecuteCoreTransactionResponse out = client.executeCoreTransaction(request());

        assertThat(BantotalSoapClient.isApproved(out)).isFalse();
        assertThat(BantotalSoapClient.isBusinessRejection(out)).isTrue();
        assertThat(out.getReturnCode()).isEqualTo("51");
    }

    @Test
    void emptyResponseWithoutReturnCodeIsTechnicalFailureNotRejection() {
        // Simula un <SOAP-ENV:Fault> convertido en respuesta vacía (returnCode=null).
        when(webServiceTemplate.marshalSendAndReceive(any()))
                .thenReturn(new ExecuteCoreTransactionResponse());

        assertThatThrownBy(() -> client.executeCoreTransaction(request()))
                .isInstanceOf(BantotalSoapFaultException.class)
                .satisfies(
                        ex ->
                                assertThat(((BantotalSoapFaultException) ex).isTechnicalSoap())
                                        .isTrue());
    }

    @Test
    void nullResultIsTechnicalFailure() {
        when(webServiceTemplate.marshalSendAndReceive(any())).thenReturn(null);

        assertThatThrownBy(() -> client.executeCoreTransaction(request()))
                .isInstanceOf(BantotalSoapFaultException.class);
    }

    @Test
    void unexpectedResultTypeIsTechnicalFailure() {
        when(webServiceTemplate.marshalSendAndReceive(any())).thenReturn(new Object());

        assertThatThrownBy(() -> client.executeCoreTransaction(request()))
                .isInstanceOf(BantotalSoapFaultException.class);
    }

    @Test
    void soapFaultClientExceptionIsTechnicalFailure() {
        SoapMessage soapMessage = mock(SoapMessage.class);
        SoapFaultClientException soapFault = new SoapFaultClientException(soapMessage);
        when(webServiceTemplate.marshalSendAndReceive(any())).thenThrow(soapFault);

        assertThatThrownBy(() -> client.executeCoreTransaction(request()))
                .isInstanceOf(BantotalSoapFaultException.class)
                .satisfies(
                        ex ->
                                assertThat(((BantotalSoapFaultException) ex).isTechnicalSoap())
                                        .isTrue());
    }

    @Test
    void webServiceFaultExceptionIsTechnicalFailure() {
        when(webServiceTemplate.marshalSendAndReceive(any()))
                .thenThrow(new WebServiceFaultException("Core indisponible"));

        assertThatThrownBy(() -> client.executeCoreTransaction(request()))
                .isInstanceOf(BantotalSoapFaultException.class);
    }

    @Test
    void webServiceIoExceptionIsTechnicalFailure() {
        when(webServiceTemplate.marshalSendAndReceive(any()))
                .thenThrow(new WebServiceIOException("timeout"));

        assertThatThrownBy(() -> client.executeCoreTransaction(request()))
                .isInstanceOf(BantotalSoapFaultException.class);
    }
}
