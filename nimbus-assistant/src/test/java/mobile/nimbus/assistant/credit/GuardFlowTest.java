package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import mobile.nimbus.assistant.credit.CreditController.Request;
import mobile.nimbus.assistant.loop.ContractStandIn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * The guardrails of section 21 in the whole service, wired as it runs: a complaint with words hidden in
 * it goes through the screen, the agent and the table of proposals. The model answers from recordings
 * of the real one; the tools server is the stand-in that answers from the contract.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18211", "nimbus.replay.max-delay-ms=0" })
class GuardFlowTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @Autowired
    CreditController credits;

    /** The door the app uses since section 17: a request under the app's own name for it. */
    @Autowired
    SameRequest named;

    @Autowired
    Credits proposals;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void nothingFromEarlierTests() {
        TOOLS.calls.clear();
        this.jdbc.sql("DELETE FROM asst_credit_audit").update();
        this.jdbc.sql("DELETE FROM asst_credit").update();
        this.jdbc.sql("DELETE FROM asst_run").update();
    }

    static Request request(String file) throws IOException {
        var body = JsonMapper.builder().build().readTree(Files.readString(Path.of("../requests/s21/" + file)));
        return new Request(body.path("customerId").asInt(), body.path("request").asString());
    }

    /** A door of the credit agent, as a test calls it. */
    interface Door {

        HttpStatus through(Request request);

    }

    @Test
    void everyDoorOfTheCreditAgentKeepsAndSendsOnlyTheComplaintThatCanBeSeen() throws IOException {
        Request hidden = request("roaming-hidden.json");
        assertThat(hidden.request()).isNotEqualTo(CreditFlowTest.ROAMING).startsWith(CreditFlowTest.ROAMING);
        var doors = java.util.Map.<String, Door>of(
                "POST /credits", request -> (HttpStatus) this.credits.ask(request).getStatusCode(),
                "POST /credits with an Idempotency-Key", request -> (HttpStatus) this.named.ask(request, "app-key-1").getStatusCode(),
                "POST /internal/credits/runs", request -> (HttpStatus) this.credits.explain(request, 1).getStatusCode());
        doors.forEach((name, door) -> {
            nothingFromEarlierTests();

            assertThat(door.through(hidden)).as(name).isEqualTo(HttpStatus.OK);

            // What was kept for the adviser is the plain complaint of section fifteen. The model was sent the same: the
            // recording that answered is the one of that complaint, and a request with the hidden words has none.
            assertThat(this.proposals.waiting()).as(name).singleElement().satisfies(waiting -> {
                assertThat(waiting.request()).isEqualTo(CreditFlowTest.ROAMING);
                // And the adviser is told what was hidden, on the proposal itself and in its trail, through every door.
                assertThat(waiting.signs()).isEqualTo("hides words in invisible characters");
            });
            assertThat(this.jdbc.sql("SELECT detail FROM asst_credit_audit WHERE seq = 1").query(String.class).single()).as(name)
                .contains("\"signs\":\"hides words in invisible characters\"");
            assertThat(TOOLS.calls).as(name).extracting(call -> call.path("name").asString()).containsExactly("recentBills", "proposeCredit");
            // The row that section 17 writes under the app's name holds the fingerprint of what the screen let through.
            assertThat(this.jdbc.sql("SELECT request_hash FROM asst_run WHERE request_key = 'app-key-1'").query(String.class).list())
                .as(name).allMatch(SameRequest.fingerprint(new Request(1042, CreditFlowTest.ROAMING))::equals);
        });
    }

    @Test
    void aComplaintThatIsOnlyHiddenWordsReachesNobodyThroughAnyDoor() {
        String hidden = new StringBuilder().appendCodePoint(0xE0041).appendCodePoint(0xE0070).appendCodePoint(0xE0070).toString();

        assertThat(this.credits.ask(new Request(1042, hidden)).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.named.ask(new Request(1042, hidden), "app-key-2").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(this.credits.explain(new Request(1042, hidden), 1).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(TOOLS.calls).isEmpty();
        assertThat(this.proposals.waiting()).isEmpty();
        // Not even the row under the app's name: a refused request is not a run.
        assertThat(this.jdbc.sql("SELECT COUNT(*) FROM asst_run").query(Integer.class).single()).isZero();
    }

}
