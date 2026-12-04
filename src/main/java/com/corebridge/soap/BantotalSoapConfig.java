package com.corebridge.soap;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.transport.http.HttpUrlConnectionMessageSender;

/**
 * Configuración SOAP de Bantotal.
 *
 * <p>Registra un {@link Jaxb2Marshaller} Jakarta ({@code jakarta.xml.bind.*}) apuntando al paquete
 * generado desde {@code bantotal-core.xsd} ({@code com.corebridge.soap.bantotal}) y un {@link
 * WebServiceTemplate} con timeouts configurables. También expone {@code MessageDispatcherServlet}
 * en {@code /ws/*} para el {@link BantotalMockSoapEndpoint} local.
 *
 * <p>Configurable: {@code ${BANTOTAL_SOAP_URL:http://localhost:8080/ws/bantotal}} y {@code
 * bantotal.soap.connect-timeout-ms} / {@code bantotal.soap.read-timeout-ms} en {@code
 * application.yml}.
 */
@Configuration
public class BantotalSoapConfig {

    /** Namespace del contrato Bantotal (`bantotal-core.xsd`). */
    public static final String NAMESPACE_URI = "http://corebridge.com/soap/bantotal";

    /** Paquete JAXB generado por `jaxb2-maven-plugin`. */
    public static final String JAXB_PACKAGE = "com.corebridge.soap.bantotal";

    @Bean
    public Jaxb2Marshaller bantotalJaxb2Marshaller() {
        Jaxb2Marshaller marshaller = new Jaxb2Marshaller();
        marshaller.setPackagesToScan(JAXB_PACKAGE);
        return marshaller;
    }

    @Bean
    public WebServiceTemplate bantotalWebServiceTemplate(
            Jaxb2Marshaller bantotalJaxb2Marshaller,
            @Value("${bantotal.soap.url:http://localhost:8080/ws/bantotal}") String bantotalSoapUrl,
            @Value("${bantotal.soap.connect-timeout-ms:5000}") long connectTimeoutMs,
            @Value("${bantotal.soap.read-timeout-ms:10000}") long readTimeoutMs) {
        WebServiceTemplate template = new WebServiceTemplate(bantotalJaxb2Marshaller);
        template.setDefaultUri(bantotalSoapUrl);
        template.setMarshaller(bantotalJaxb2Marshaller);
        template.setUnmarshaller(bantotalJaxb2Marshaller);

        HttpUrlConnectionMessageSender messageSender = new HttpUrlConnectionMessageSender();
        messageSender.setConnectionTimeout(Duration.ofMillis(connectTimeoutMs));
        messageSender.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        template.setMessageSender(messageSender);

        return template;
    }
}
