package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;

import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer.Busy;
import mobile.nimbus.lines.LineAnswer.Known;
import mobile.nimbus.lines.LineAnswer.Unavailable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webservices.client.WebServiceTemplateBuilder;

/**
 * Lab s18, part 5. The next release of the provisioning platform says three things that the
 * translation has never heard. Copy this file to
 * nimbus-tools/src/test/java/mobile/nimbus/lines/ and make it pass by changing LegacyLines.
 *
 * The first two tests fail until you do. The third passes already, and must keep passing.
 */
class LabNextReleaseTest {

    private final FakeProvisioning platform = new FakeProvisioning();

    private final Customers customers = mock(Customers.class);

    private Lines lines;

    @BeforeEach
    void start() {
        given(this.customers.byId(1105)).willReturn(Optional.of(new Customer(1105, "Farah Qureshi", "+915550101105", "PP-299", "S")));
        this.lines = new LegacyLines(this.customers,
                new Provisioning(new WebServiceTemplateBuilder(), this.platform.url(), Duration.ofSeconds(2), Duration.ofSeconds(2)),
                mock(LineEvents.class), InstantSource.fixed(Instant.parse("2026-11-27T04:00:00Z")), Duration.ofSeconds(7));
    }

    @AfterEach
    void stop() {
        this.platform.close();
    }

    @Test
    void theNewWordForABarredLineIsABarredLine() {
        this.platform.answers(200, FakeProvisioning.lineStatus("+915550101105", "SUSPENDED"));

        assertThat(this.lines.of(1105)).isInstanceOfSatisfying(Known.class,
                known -> assertThat(known.line().state()).isEqualTo(State.BARRED));
    }

    @Test
    void theNewWayOfSayingBusyIsBusy() {
        this.platform.answers(500, FakeProvisioning.fault("soapenv:Server", "PRV-429 Too many requests, retry later"));

        assertThat(this.lines.of(1105)).isEqualTo(new Busy());
    }

    @Test
    void aNumberThatThePlatformDoesNotKnowIsNotACustomerThatNobodyKnows() {
        // The customer service knows this customer. If the platform does not, the two systems disagree,
        // and that is for somebody of ours to look at: it is not "no such customer".
        this.platform.answers(500, FakeProvisioning.fault("soapenv:Client", "PRV-404 Unknown subscriber"));

        assertThat(this.lines.of(1105)).isEqualTo(new Unavailable());
    }

}
