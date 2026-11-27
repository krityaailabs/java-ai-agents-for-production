package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Proposal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The rows in which proposals wait. Each test has a database of its own, in memory.
 */
class CreditsTest {

    static final String CHECKED = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"description\":\"International roaming pack, 7 days\","
            + "\"chargeAmount\":399.0,\"amount\":399.0,\"reason\":\"Customer says they did not travel.\"}";

    static Parked parked(String runId, int customerId) {
        return new Parked(runId, customerId, "Take the roaming pack off my bill.",
                new Proposal("call_2", "proposeCredit", "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}", CHECKED),
                "{\"format\":1,\"id\":\"" + runId + "\"}");
    }

    final JdbcClient jdbc = TestDatabase.client();

    final Credits credits = new Credits(this.jdbc);

    @Test
    void aParkedRunIsARowWithTheChargeAsBillingHasItAndTheRunAsText() {
        String meanwhile = this.credits.park(parked("run-1", 1042));

        Credit one = this.credits.find("run-1").orElseThrow();
        assertThat(one.status()).isEqualTo(Credits.WAITING);
        assertThat(one.customerId()).isEqualTo(1042);
        assertThat(one.request()).isEqualTo("Take the roaming pack off my bill.");
        assertThat(one.billId()).isEqualTo(90311);
        assertThat(one.chargeCode()).isEqualTo("ROAM");
        assertThat(one.chargeAmount()).isEqualTo(new BigDecimal("399.00"));
        assertThat(one.amount()).isEqualTo(new BigDecimal("399.00"));
        assertThat(this.credits.runOf("run-1")).contains("{\"format\":1,\"id\":\"run-1\"}");
        assertThat(meanwhile).isEqualTo("I have asked an adviser to decide on a credit of ₹399.00 for the charge "
                + "\"International roaming pack, 7 days\" on bill 90311. Nothing has been changed yet. Your reference is run-1.");
    }

    @Test
    void anotherObjectOnTheSameDatabaseSeesTheSameRows() {
        this.credits.park(parked("run-1", 1042));
        this.credits.park(parked("run-2", 1105));

        // What a restart is, as far as this class can tell: a new object, and the same database.
        var afterARestart = new Credits(this.jdbc);

        assertThat(afterARestart.waiting()).extracting(Credit::reference).containsExactly("run-1", "run-2");
        assertThat(afterARestart.find("run-3")).isEmpty();
    }

}
