package mobile.nimbus.lines;

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlRootElement;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;
import org.springframework.oxm.jaxb.Jaxb2Marshaller;
import org.springframework.ws.client.core.WebServiceTemplate;

/**
 * Asks the provisioning platform about a line, in the platform's own language: SOAP 1.1 over
 * HTTP, one operation, GetLineStatus. The platform has no description of itself that a tool
 * could read, so the two messages below were written by hand from what it sends and accepts.
 */
public class Provisioning {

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

    public Provisioning(WebServiceTemplateBuilder builder, @Value("${nimbus.provisioning.url}") String url) {
        Jaxb2Marshaller xml = new Jaxb2Marshaller();
        xml.setClassesToBeBound(Request.class, Response.class);
        this.soap = builder.setDefaultUri(url).setMarshaller(xml).setUnmarshaller(xml).build();
    }

    /** What the platform says about a number: its word for the state of the line, as it sent it. */
    public String lineStatus(String msisdn) {
        Request request = new Request();
        request.msisdn = msisdn;
        Response response = (Response) this.soap.marshalSendAndReceive(request);
        return response.lineStatus;
    }

}
