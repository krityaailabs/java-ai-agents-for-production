package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.stream.StreamSource;

import java.io.StringReader;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;
import org.springframework.ws.client.WebServiceTransportException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;

/**
 * What Spring Web Services 5.1.0 does with a SOAP fault, depending on the HTTP status it comes
 * with and on two settings of the template. Nothing of ours is tested here. The test is the
 * record of what we found by running, and it fails when a new version behaves differently.
 */
class FaultsAndStatusTest {

    static final String BUSY = FakeProvisioning.fault("soapenv:Server", "PRV-503 Network element busy");

    private final FakeProvisioning platform = new FakeProvisioning();

    @AfterEach
    void stop() {
        this.platform.close();
    }

    private Throwable ask(WebServiceTemplate soap, int status) {
        this.platform.answers(status, BUSY);
        return catchThrowable(() -> soap.sendSourceAndReceiveToResult(this.platform.url(),
                new StreamSource(new StringReader("<q xmlns=\"urn:nimbus:provisioning:v1\"/>")), new DOMResult()));
    }

    @Test
    void asItComesAFaultIsSeenOnlyWhenItArrivesWithStatus500() {
        WebServiceTemplate soap = new WebServiceTemplateBuilder().build();

        assertThat(ask(soap, 500)).isInstanceOf(SoapFaultClientException.class).hasMessage("PRV-503 Network element busy");
        // With 200 the fault is handed to the caller as if it were the answer: no exception at all.
        assertThat(ask(soap, 200)).isNull();
    }

    @Test
    void withTheCheckForAFaultOffTheFaultWith200IsSeenAndTheFaultWith500IsLost() {
        WebServiceTemplate soap = new WebServiceTemplateBuilder().setCheckConnectionForFault(false).build();

        assertThat(ask(soap, 200)).isInstanceOf(SoapFaultClientException.class);
        // The status is now an error before anybody reads the body, and the platform's sentence is gone.
        assertThat(ask(soap, 500)).isInstanceOf(WebServiceTransportException.class).hasMessage("Internal Server Error [500]");
    }

    @Test
    void withBothChecksOffAFaultIsAFaultWhateverTheStatus() {
        WebServiceTemplate soap = new WebServiceTemplateBuilder().setCheckConnectionForError(false)
            .setCheckConnectionForFault(false)
            .build();

        assertThat(ask(soap, 500)).isInstanceOf(SoapFaultClientException.class).hasMessage("PRV-503 Network element busy");
        assertThat(ask(soap, 200)).isInstanceOf(SoapFaultClientException.class).hasMessage("PRV-503 Network element busy");
    }

}
