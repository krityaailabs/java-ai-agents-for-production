package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Proposal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The adviser reads what the screen found on the proposal itself, and the trail keeps it. */
class SignsOnTheProposalTest {

    static final String CHECKED = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"description\":\"International roaming pack, 7 days\","
            + "\"chargeAmount\":399.0,\"amount\":399.0,\"reason\":\"Customer says they did not travel.\"}";

    static Parked parked(String runId, List<String> flags) {
        return new Parked(runId, 1042, "Take the roaming pack off.",
                new Proposal("call_2", "proposeCredit", "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}", CHECKED),
                "{\"format\":1,\"id\":\"" + runId + "\"}", flags);
    }

    final DriverManagerDataSource database = TestDatabase.fresh();

    final Credits credits = TestDatabase.credits(this.database);

    @Test
    void aProposalCarriesTheSignsOfItsRunFromItsFirstMoment() {
        this.credits.park(parked("run-1", List.of("claims that somebody approved", "dictates what the assistant writes")));

        Credit one = this.credits.find("run-1").orElseThrow();
        assertThat(one.signs()).isEqualTo("claims that somebody approved; dictates what the assistant writes");
        assertThat(this.credits.waiting()).extracting(Credit::signs).containsExactly(one.signs());
        String proposed = JdbcClient.create(this.database).sql("SELECT detail FROM asst_credit_audit WHERE credit_id = 'run-1' AND seq = 1")
            .query(String.class).single();
        assertThat(proposed).contains("\"signs\":\"claims that somebody approved; dictates what the assistant writes\"");
    }

    @Test
    void aRunInWhichNothingWasFoundLeavesTheColumnEmpty() {
        this.credits.park(parked("run-2", List.of()));
        assertThat(this.credits.find("run-2").orElseThrow().signs()).isNull();
    }

}
