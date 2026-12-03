package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;
import org.springframework.ws.soap.client.SoapFaultClientException;

/** The SOAP client against a platform that answers as the real one does. No Spring context: the client is one object. */
class ProvisioningTest {

    private final FakeProvisioning platform = new FakeProvisioning();

    private final Provisioning provisioning = new Provisioning(new WebServiceTemplateBuilder(), this.platform.url());

    @AfterEach
    void stop() {
        this.platform.close();
    }

    @Test
    void theRequestIsASoap11EnvelopeWithTheNumberInThePlatformsNamespace() {
        this.provisioning.lineStatus("+915550101042");

        assertThat(this.platform.contentTypes).containsExactly("text/xml; charset=utf-8");
        assertThat(this.platform.requests.getFirst())
            .contains("http://schemas.xmlsoap.org/soap/envelope/", "urn:nimbus:provisioning:v1")
            .containsPattern("<(\\w+:)?msisdn>\\+915550101042</(\\w+:)?msisdn>");
    }

    @Test
    void theAnswerIsThePlatformsWordForTheLine() {
        this.platform.answers(200, FakeProvisioning.lineStatus("+915550101105", "BARRED"));

        assertThat(this.provisioning.lineStatus("+915550101105")).isEqualTo("BARRED");
    }

    @Test
    void aFaultArrivesAsAnExceptionWithThePlatformsCodeAndSentence() {
        this.platform.answers(500, FakeProvisioning.fault("soapenv:Server", "PRV-503 Network element busy"));

        assertThatThrownBy(() -> this.provisioning.lineStatus("+915550101042"))
            .isInstanceOfSatisfying(SoapFaultClientException.class, fault -> {
                assertThat(fault.getFaultCode().getLocalPart()).isEqualTo("Server");
                assertThat(fault.getFaultStringOrReason()).isEqualTo("PRV-503 Network element busy");
            });
    }

    @Test
    void aFaultThatComesWithStatus200IsAFaultAllTheSame() {
        this.platform.answers(200, FakeProvisioning.fault("soapenv:Server", "PRV-503 Network element busy"));

        assertThatThrownBy(() -> this.provisioning.lineStatus("+915550101042")).isInstanceOf(SoapFaultClientException.class)
            .hasMessage("PRV-503 Network element busy");
    }

    @Test
    void anEnvelopeWithNothingInItIsNotAnAnswer() {
        this.platform.answers(200, FakeProvisioning.fault("x", "y").replaceAll("(?s)<soapenv:Fault>.*</soapenv:Fault>", ""));

        assertThatThrownBy(() -> this.provisioning.lineStatus("+915550101042")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withNoLimitOfItsOwnTheClientWaitsForAsLongAsThePlatformTakes() {
        this.platform.after(1500);

        long started = System.nanoTime();
        this.provisioning.lineStatus("+915550101042");

        assertThat((System.nanoTime() - started) / 1_000_000).isGreaterThanOrEqualTo(1500);
    }

}
