package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Optional;

import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer.Known;
import mobile.nimbus.lines.LineAnswer.NoSuchCustomer;
import mobile.nimbus.lines.LineAnswer.Unavailable;

import org.junit.jupiter.api.Test;

/** The translation, with the two old systems replaced by mocks: each test is one decision about their words. */
class LegacyLinesTest {

    private final Customers customers = mock(Customers.class);

    private final Provisioning provisioning = mock(Provisioning.class);

    private final Lines lines = new LegacyLines(this.customers, this.provisioning);

    private void customer(int id, String msisdn, String stat) {
        given(this.customers.byId(id)).willReturn(Optional.of(new Customer(id, "A Name", msisdn, "PP-499", stat)));
    }

    @Test
    void anActiveLineIsALineThatWorksAndOnlyFourDigitsOfTheNumberComeOut() {
        customer(1042, "+915550101042", "A");
        given(this.provisioning.lineStatus("+915550101042")).willReturn("ACTIVE");

        assertThat(this.lines.of(1042)).isEqualTo(new Known(new Line("1042", State.WORKING)));
    }

    @Test
    void aBarredLineIsBarred() {
        customer(1105, "+915550101105", "S");
        given(this.provisioning.lineStatus("+915550101105")).willReturn("BARRED");

        assertThat(this.lines.of(1105)).isEqualTo(new Known(new Line("1105", State.BARRED)));
    }

    @Test
    void aClosedAccountHasNoLineAndTheNetworkIsNotAsked() {
        customer(1288, "+915550101288", "C");

        assertThat(this.lines.of(1288)).isEqualTo(new Known(new Line("1288", State.CLOSED)));
        verifyNoInteractions(this.provisioning);
    }

    @Test
    void whenTheTwoSystemsDisagreeTheNetworkIsBelieved() {
        customer(1105, "+915550101105", "S");
        given(this.provisioning.lineStatus("+915550101105")).willReturn("ACTIVE");

        assertThat(this.lines.of(1105)).isEqualTo(new Known(new Line("1105", State.WORKING)));
    }

    @Test
    void aCustomerThatNobodyKnowsIsEmptyAndTheNetworkIsNotAsked() {
        given(this.customers.byId(4711)).willReturn(Optional.empty());

        assertThat(this.lines.of(4711)).isEqualTo(new NoSuchCustomer());
        verifyNoInteractions(this.provisioning);
    }

    @Test
    void aWordOfTheNetworkThatNobodyHasExplainedIsNotGuessedAt() {
        customer(1042, "+915550101042", "A");
        given(this.provisioning.lineStatus("+915550101042")).willReturn("SUSPENDED");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
    }

    @Test
    void aStatusLetterThatNobodyHasExplainedIsNotGuessedAtEither() {
        customer(1042, "+915550101042", "X");

        assertThat(this.lines.of(1042)).isEqualTo(new Unavailable());
        verifyNoInteractions(this.provisioning);
    }

}
