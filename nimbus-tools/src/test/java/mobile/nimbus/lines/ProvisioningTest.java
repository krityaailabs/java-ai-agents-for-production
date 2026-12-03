package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.soap.client.SoapFaultClientException;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.diff.Diff;

/** The SOAP client against a platform that answers as the real one does. No Spring context: the client is one object. */
class ProvisioningTest {

    private final FakeProvisioning platform = new FakeProvisioning();

    private final Provisioning provisioning = new Provisioning(new WebServiceTemplateBuilder(), this.platform.url(),
            Duration.ofSeconds(2), Duration.ofMillis(600));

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
    void theRequestSaysWhatTheRecordedRequestSays() {
        this.provisioning.lineStatus("+915550101042");

        // The recordings were made with the recorded requests. If ours says something else, they prove nothing about ours.
        Diff difference = DiffBuilder.compare(Recorded.example("working").request())
            .withTest(this.platform.requests.getFirst())
            .ignoreWhitespace()
            .checkForSimilar()
            .build();
        assertThat(difference.hasDifferences()).as(difference.toString()).isFalse();
    }

    @Test
    void theAnswerIsThePlatformsWordForTheLine() {
        this.platform.answersAsRecorded("barred");

        assertThat(this.provisioning.lineStatus("+915550101105")).isEqualTo("BARRED");
    }

    @Test
    void aFaultArrivesAsAnExceptionWithThePlatformsCodeAndSentence() {
        this.platform.answersAsRecorded("busy");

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
    void anAnswerThatTakesLongerThanTheLimitIsGivenUpAtTheLimit() {
        this.platform.after(3000);

        long started = System.nanoTime();
        assertThatThrownBy(() -> this.provisioning.lineStatus("+915550101042")).isInstanceOf(WebServiceIOException.class);

        assertThat((System.nanoTime() - started) / 1_000_000).isBetween(600L, 2500L);
    }

    @Test
    void anAnswerInsideTheLimitIsWaitedFor() {
        this.platform.after(300);

        assertThat(this.provisioning.lineStatus("+915550101042")).isEqualTo("ACTIVE");
    }

}
