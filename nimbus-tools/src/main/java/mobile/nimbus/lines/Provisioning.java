package mobile.nimbus.lines;

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlRootElement;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.webservices.client.WebServiceMessageSenderFactory;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;

/**
 * Asks the provisioning platform about a line, in the platform's own language: SOAP 1.1 over
 * HTTP, one operation, GetLineStatus. The platform has no description of itself that a tool
 * could read, so the two messages below were written by hand from what it sends and accepts.
 */
class Provisioning {

    static final String NAMESPACE = "urn:nimbus:provisioning:v1";

    @XmlRootElement(name = "GetLineStatusRequest", namespace = NAMESPACE)
    @XmlAccessorType(XmlAccessType.FIELD)
    static class Request {

        @XmlElement(namespace = NAMESPACE)
        String msisdn;

    }

    @XmlRootElement(name = "GetLineStatusResponse", namespace = NAMESPACE)
    @XmlAccessorType(XmlAccessType.FIELD)
    static class Response {

        @XmlElement(namespace = NAMESPACE)
        String msisdn;

        @XmlElement(namespace = NAMESPACE)
        String lineStatus;

    }

    private final WebServiceTemplate soap;

    Provisioning(WebServiceTemplateBuilder builder, @Value("${nimbus.provisioning.url}") String url,
            @Value("${nimbus.provisioning.connect-timeout}") Duration connectTimeout,
            @Value("${nimbus.provisioning.read-timeout}") Duration readTimeout) {
        Jaxb2Marshaller xml = new Jaxb2Marshaller();
        xml.setClassesToBeBound(Request.class, Response.class);
        // Limits of this client's own. Without them it takes the limits that the service has for every
        // HTTP client, and those were chosen for billing, which answers in milliseconds.
        HttpClientSettings limits = HttpClientSettings.defaults().withConnectTimeout(connectTimeout).withReadTimeout(readTimeout);
        this.soap = builder.httpMessageSenderFactory(WebServiceMessageSenderFactory.http(limits))
            .setDefaultUri(url)
            .setMarshaller(xml)
            .setUnmarshaller(xml)
            // By default the HTTP status decides what an answer is: 500 is looked at for a fault, 200 is not,
            // and any other error status is not read at all. This platform sends a fault with 500. A proxy in
            // front of it need not. With both checks off, every answer is read and looked at for a fault.
            // FaultsAndStatusTest shows what each setting does.
            .setCheckConnectionForError(false)
            .setCheckConnectionForFault(false)
            .build();
    }

    /** What the platform says about a number: its word for the state of the line, as it sent it. */
    String lineStatus(String msisdn) {
        Request request = new Request();
        request.msisdn = msisdn;
        Response response = (Response) this.soap.marshalSendAndReceive(request);
        if (response == null || response.lineStatus == null) {
            // HTTP 200 and an envelope with nothing in it that we asked for.
            throw new IllegalStateException("The network answered without a line status");
        }
        return response.lineStatus;
    }

}
