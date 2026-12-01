package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.ContractStandIn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The desk's writer against a stand-in that answers from the tools server's contract. Three
 * answers must be told apart: written; refused, so the proposal is closed; and not known, so it
 * stays approved and is asked for again. The protocol has one flag for every tool error, so the
 * last two are told apart by the server's sentence for "could not be fetched", which is in the
 * contract: a change to it on the server's side fails this test.
 */
class DeskWriterTest {

    final ContractStandIn server = ContractStandIn.start();

    final DeskWriter writer = new DeskWriter(this.server.url(), Duration.ofSeconds(10), Duration.ofSeconds(1),
            new AccessTokens("credit-desk", "not-used", "credits:apply", "http://localhost:9000"));

    @AfterEach
    void stopServer() {
        this.server.close();
    }

    static Credit approved(int billId, String code, String amount) {
        return new Credit("ref-1", 1042, "Take it off.", billId, code, "a charge", new BigDecimal(amount), new BigDecimal(amount),
                "The model's reason.", Credits.APPROVED, Instant.now(), "asha.k", null, Instant.now(), 0, null, null, null, null, null);
    }

    @Test
    void aCreditThatTheServerWroteIsWritten() {
        assertThatCode(() -> this.writer.write(approved(90311, "ROAM", "399.00"))).doesNotThrowAnyException();

        // What went beside the arguments: the customer, who approved, and our reference.
        var call = this.server.calls.getLast();
        assertThat(call.path("_meta").path("mobile.nimbus/approvedBy").asString()).isEqualTo("asha.k");
        assertThat(call.path("_meta").path("mobile.nimbus/reference").asString()).isEqualTo("ref-1");
        // And, from section 17, how long the desk waits: its 10 seconds less the margin of 1, as a number.
        assertThat(call.path("_meta").path("mobile.nimbus/budgetMillis").isNumber()).isTrue();
        assertThat(call.path("_meta").path("mobile.nimbus/budgetMillis").asLong()).isEqualTo(9_000);
        // Billing's reason is ours, not the model's.
        assertThat(call.path("arguments").path("reason").asString()).isEqualTo("Asked for by the customer in the app, checked, and approved by an adviser.");
    }

    @Test
    void aCreditThatTheServerRefusesIsARefusalWithTheServersSentence() {
        assertThatThrownBy(() -> this.writer.write(approved(90311, "TAX", "190.62")))
            .isInstanceOf(ToolRefusal.class)
            .hasMessage("Tax is not credited by itself. Billing works it out again on the next bill.");
    }

    @Test
    void whenTheServerHadNotEnoughTimeLeftNothingWasWrittenAndItIsNeitherARefusalNorUnknown() {
        assertThatThrownBy(() -> this.writer.write(approved(90311, "ROAM", "199.50")))
            .isInstanceOf(DeskWriter.NotStarted.class)
            .isNotInstanceOf(ToolRefusal.class);
    }

    @Test
    void aCreditIsTakenBackUnderItsOwnReferenceAndWhoAskedForIt() {
        Credit written = approved(90311, "ROAM", "399.00");
        Credit back = new Credit(written.reference(), written.customerId(), written.request(), written.billId(), written.chargeCode(),
                written.description(), written.chargeAmount(), written.amount(), written.reason(), Credits.REVERSING, written.since(),
                written.decidedBy(), null, written.decidedAt(), 0, null, null, null, "asha.k", "It was given twice.");

        assertThatCode(() -> this.writer.reverse(back)).doesNotThrowAnyException();

        var call = this.server.calls.getLast();
        assertThat(call.path("name").asString()).isEqualTo("reverseCredit");
        assertThat(call.path("_meta").path("mobile.nimbus/reference").asString()).isEqualTo("ref-1");
        assertThat(call.path("_meta").path("mobile.nimbus/approvedBy").asString()).isEqualTo("asha.k");
    }

    @Test
    void whenTheServerCouldNotAskBillingTheOutcomeIsNotKnownAndItIsNotARefusal() {
        assertThatThrownBy(() -> this.writer.write(approved(99001, "ROAM", "399.00")))
            .isInstanceOf(IllegalStateException.class)
            .isNotInstanceOf(ToolRefusal.class)
            .hasMessageContaining("could not say whether billing took the credit");
    }

}
