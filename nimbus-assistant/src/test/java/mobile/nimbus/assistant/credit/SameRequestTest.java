package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;

import mobile.nimbus.assistant.loop.ContractStandIn;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Section 17: the same request, sent twice under the app's name for it, over HTTP as the app sends
 * it. The model answers from the recordings of section 15; the tools server is the contract's stand-in.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18171", "nimbus.replay.max-delay-ms=0" })
class SameRequestTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    static final String ROAMING = "{\"customerId\": 1042, \"request\": \"I was charged for an international roaming pack on my last bill, "
            + "but I did not travel. Please take it off.\"}";

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
        TestLogins.trustedBy(properties);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void nothingYet() {
        this.jdbc.sql("DELETE FROM asst_run").update();
        this.jdbc.sql("DELETE FROM asst_credit_audit").update();
        this.jdbc.sql("DELETE FROM asst_credit").update();
    }

    HttpResponse<String> ask(String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/credits"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String referenceIn(String body) {
        return body.replaceAll("(?s).*\"reference\" : \"([0-9a-f-]{36})\".*", "$1");
    }

    int rows(String table) {
        return this.jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    @Test
    void theSameKeyTwiceIsOneRunOneProposalAndOneAnswer() throws Exception {
        HttpResponse<String> first = ask("app-1", ROAMING);
        int toolCalls = TOOLS.calls.size();
        HttpResponse<String> second = ask("app-1", ROAMING);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(referenceIn(second.body())).isEqualTo(referenceIn(first.body()));
        assertThat(second.body()).contains("\"status\" : \"WAITING\"");
        assertThat(rows("asst_run")).isEqualTo(1);
        assertThat(rows("asst_credit")).isEqualTo(1);
        // The second request ran nothing: no tool was called for it.
        assertThat(TOOLS.calls).hasSize(toolCalls);
    }

    @Test
    void theSameKeyWithOtherWordsIsRefusedAndNotAnsweredWithTheFirstOutcome() throws Exception {
        ask("app-2", ROAMING);

        HttpResponse<String> other = ask("app-2", ROAMING.replace("Please take it off.", "Take it off now."));

        assertThat(other.statusCode()).isEqualTo(422);
        assertThat(other.body()).contains("used for another request");
        assertThat(rows("asst_run")).isEqualTo(1);
    }

    @Test
    void withoutAKeyEveryRequestIsARequestOfItsOwnAsBefore() throws Exception {
        String first = referenceIn(ask(null, ROAMING).body());
        String second = referenceIn(ask(null, ROAMING).body());

        assertThat(first).isNotEqualTo(second);
        assertThat(rows("asst_run")).isEqualTo(2);
    }

    @Test
    void whileTheFirstRequestStillWorksTheSecondIsToldToAskAgain() throws Exception {
        // The first request with this key is at work on another instance: its lease is not over.
        this.jdbc.sql("""
                INSERT INTO asst_run (id, customer_id, status, state, owner, lease_until, attempts, created_at, updated_at, request_key, request_hash)
                VALUES ('run-busy', 1042, 'RUNNING', '', 'someone', ?, 1, now(), now(), 'app-3', ?)""")
            .params(Timestamp.from(Instant.now().plusSeconds(60)), SameRequest.fingerprint(new CreditController.Request(1042,
                    "I was charged for an international roaming pack on my last bill, but I did not travel. Please take it off.")))
            .update();

        HttpResponse<String> second = ask("app-3", ROAMING);

        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(second.headers().firstValue("Retry-After")).contains("2");
        assertThat(rows("asst_credit")).isZero();
    }

    @Test
    void whenTheFirstRequestsInstanceDiedTheSecondRequestFinishesTheRun() throws Exception {
        // The first request's instance died before the run wrote its first step: the lease ran out a moment ago.
        this.jdbc.sql("""
                INSERT INTO asst_run (id, customer_id, status, state, owner, lease_until, attempts, created_at, updated_at, request_key, request_hash)
                VALUES ('8f3a1c2e-0000-4000-8000-000000000001', 1042, 'RUNNING', '', 'dead', ?, 1, now(), now(), 'app-4', ?)""")
            .params(Timestamp.from(Instant.now().minusSeconds(1)), SameRequest.fingerprint(new CreditController.Request(1042,
                    "I was charged for an international roaming pack on my last bill, but I did not travel. Please take it off.")))
            .update();

        HttpResponse<String> second = ask("app-4", ROAMING);

        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(referenceIn(second.body())).isEqualTo("8f3a1c2e-0000-4000-8000-000000000001");
        assertThat(this.jdbc.sql("SELECT attempts FROM asst_run").query(Integer.class).single()).isEqualTo(2);
        assertThat(rows("asst_credit")).isEqualTo(1);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    Runs runs;

    @Autowired
    CreditAgent agent;

    @Test
    void whenTheFirstRequestsInstanceDiedAfterAStepTheSecondRequestGoesOnFromThatStep() throws Exception {
        // The first request's instance dies right after the run wrote its first step: the bill was read.
        var writes = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            call.callRealMethod();
            if (writes.incrementAndGet() == 2) {
                throw new CheckpointTest.Killed();
            }
            return null;
        }).when(this.runs).save(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        // The first request, as SameRequest runs it: its row under the key, then the run, which dies in its instance.
        String text = "I was charged for an international roaming pack on my last bill, but I did not travel. Please take it off.";
        String runId = java.util.UUID.randomUUID().toString();
        String owner = Runs.newOwner();
        this.runs.start(runId, 1042, "app-8", SameRequest.fingerprint(new CreditController.Request(1042, text)), owner);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.agent.handle(runId, owner, 1042, TestDatabase.typed(text), event -> {
        })).isInstanceOf(CheckpointTest.Killed.class);
        assertThat(this.jdbc.sql("SELECT state FROM asst_run").query(String.class).single()).contains("recentBills");
        org.mockito.Mockito.reset(this.runs);
        this.jdbc.sql("UPDATE asst_run SET lease_until = ?").param(Timestamp.from(Instant.now().minusSeconds(1))).update();

        HttpResponse<String> second = ask("app-8", ROAMING);

        // The second request went on from the saved step, to the one proposal of the run.
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(referenceIn(second.body())).isEqualTo(runId);
        assertThat(this.jdbc.sql("SELECT attempts FROM asst_run").query(Integer.class).single()).isEqualTo(2);
        assertThat(rows("asst_credit")).isEqualTo(1);
        assertThat(this.jdbc.sql("SELECT status FROM asst_credit").query(String.class).single()).isEqualTo(Credits.WAITING);
    }

    @Test
    void twoCustomersMayUseTheSameKey() throws Exception {
        ask("app-5", ROAMING);
        HttpResponse<String> other = ask("app-5", ROAMING.replace("1042", "1105"));

        assertThat(other.statusCode()).isEqualTo(200);
        assertThat(rows("asst_run")).isEqualTo(2);
    }

    @Test
    void aRequestThatTheJobEndedWithoutAnAnswerIsNotAnsweredUnderItsKeyAndTheAppIsToldSo() throws Exception {
        // The first request's instance died before the run wrote its first step, and the job ended the run.
        this.jdbc.sql("""
                INSERT INTO asst_run (id, customer_id, status, state, owner, lease_until, attempts, created_at, updated_at, request_key, request_hash,
                    stop, answer)
                VALUES ('run-ended', 1042, 'ENDED', '', 'dead', now(), 2, now(), now(), 'app-6', ?, 'BROKEN', ?)""")
            .params(SameRequest.fingerprint(new CreditController.Request(1042,
                    "I was charged for an international roaming pack on my last bill, but I did not travel. Please take it off.")),
                    CreditAgent.NOT_ANSWERED)
            .update();

        HttpResponse<String> again = ask("app-6", ROAMING);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.body()).contains("\"status\" : \"NOT_ANSWERED\"");
        assertThat(rows("asst_credit")).isZero();
    }

    @Test
    void aRunTakenOverTooOftenByTheAppsOwnRequestsIsEnded() throws Exception {
        // Three executions already, each died: the app's next request takes it over a fourth time, and that is one too many.
        this.jdbc.sql("""
                INSERT INTO asst_run (id, customer_id, status, state, owner, lease_until, attempts, created_at, updated_at, request_key, request_hash)
                VALUES ('run-often', 1042, 'RUNNING', 'this is not a run', 'dead', ?, 3, now(), now(), 'app-7', ?)""")
            .params(Timestamp.from(Instant.now().minusSeconds(1)), SameRequest.fingerprint(new CreditController.Request(1042,
                    "I was charged for an international roaming pack on my last bill, but I did not travel. Please take it off.")))
            .update();

        HttpResponse<String> again = ask("app-7", ROAMING);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.body()).contains("\"status\" : \"NOT_ANSWERED\"");
        assertThat(this.jdbc.sql("SELECT status FROM asst_run").query(String.class).single()).isEqualTo("ENDED");
    }
}
