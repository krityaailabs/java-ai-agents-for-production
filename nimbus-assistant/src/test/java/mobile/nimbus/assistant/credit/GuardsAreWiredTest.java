package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;

import mobile.nimbus.assistant.credit.CreditController.Answer;
import mobile.nimbus.assistant.credit.CreditController.Request;
import mobile.nimbus.assistant.guard.HandOvers;
import mobile.nimbus.assistant.guard.SwitchController;
import mobile.nimbus.assistant.guard.Switches;
import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.replay.ReplayServer;
import mobile.nimbus.assistant.team.Specialists;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The switches, the rules and the hand-over in the service as Spring wires it. Each of these tests fails when
 * one line of wiring is taken out: the switched model as the model every loop is given, the credit agent's own
 * switch, the doors, the rules of each loop. The tests of the parts cannot see that, because they wire the parts themselves.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18213", "nimbus.replay.max-delay-ms=0" })
class GuardsAreWiredTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandInAndTheTokensAreTheTests(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
        TestLogins.trustedBy(properties);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @LocalServerPort
    int port;

    /** The loop of the self-service assistant: the only loop that is a bean. */
    @Autowired
    AgentLoop selfService;

    @Autowired
    CreditController credits;

    @Autowired
    SameRequest named;

    @Autowired
    Credits proposals;

    @Autowired
    Specialists specialists;

    @Autowired
    Switches switches;

    @Autowired
    HandOvers handOvers;

    @Autowired
    ReplayServer replay;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void nothingFromEarlierTests() {
        TOOLS.calls.clear();
        for (String table : List.of("asst_credit_audit", "asst_credit", "asst_run", "asst_handover")) {
            this.jdbc.sql("DELETE FROM " + table).update();
        }
    }

    @AfterEach
    void everythingOnAgain() {
        Switches.NAMES.forEach(name -> this.switches.press(name, true, "The test is over.", "a test"));
    }

    @Test
    void theSwitchForEveryModelStopsEveryLoopBeforeItsNextCallAndNoRequestLeavesTheService() {
        this.switches.press(Switches.MODEL, false, "A test presses it.", "a test");
        int before = this.replay.requestsSoFar();

        Run question = this.selfService.run(1042, "Is my newest bill paid?");
        ResponseEntity<Answer> complaint = this.credits.ask(new Request(1042, CreditFlowTest.ROAMING));
        // The specialist of section sixteen is a loop on the same model. It hands back that it vouches for nothing.
        Specialists.HandBack specialist = this.specialists.bills(1042, "Is my newest bill paid?");

        assertThat(question.stop()).isEqualTo(StopReason.SWITCHED_OFF);
        assertThat(question.answer()).contains("switched off").doesNotContain("adviser");
        assertThat(complaint.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(complaint.getBody().status()).isEqualTo(CreditController.SWITCHED_OFF);
        assertThat(specialist.answered()).isFalse();
        assertThat(specialist.amounts()).isEmpty();
        assertThat(this.replay.requestsSoFar()).isEqualTo(before);
        assertThat(TOOLS.calls).isEmpty();
        assertThat(this.proposals.waiting()).isEmpty();
        // "Switched off" promises no adviser, so nothing is written for one.
        assertThat(this.handOvers.open()).isEmpty();
    }

    @Test
    void theCreditAgentsSwitchStopsTheCreditAgentAndLeavesTheAssistantAlone() {
        this.switches.press(Switches.CREDITS, false, "A test presses it.", "a test");
        int before = this.replay.requestsSoFar();

        assertThat(this.credits.ask(new Request(1042, CreditFlowTest.ROAMING)).getBody().status()).isEqualTo(CreditController.SWITCHED_OFF);
        assertThat(this.replay.requestsSoFar()).isEqualTo(before);

        assertThat(this.selfService.run(1042, "What is your favourite colour?").stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(this.replay.requestsSoFar()).isGreaterThan(before);
    }

    /** The switch stops the agent, not a person's yes: what an adviser approves while it is off is still written, once. */
    @Test
    void aCreditThatAnAdviserApprovesWhileTheSwitchIsOffIsStillWritten() {
        String reference = this.credits.ask(new Request(1042, CreditFlowTest.ROAMING)).getBody().reference();
        this.switches.press(Switches.CREDITS, false, "A test presses it.", "a test");

        assertThat(this.credits.decide(reference, new CreditController.Decision(true, null, null), CreditFlowTest.adviser("asha.k"))
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(TOOLS.calls.stream().filter(call -> call.path("name").asString().equals("applyCredit"))).hasSize(1);
    }

    @Test
    void aRequestUnderTheAppsKeyThatASwitchStoppedIsNotKeptAsItsAnswer() {
        this.switches.press(Switches.CREDITS, false, "A test presses it.", "a test");
        assertThat(this.named.ask(new Request(1042, CreditFlowTest.ROAMING), "app-key-off").getStatusCode())
            .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        this.switches.press(Switches.CREDITS, true, "Looked at; it was nothing.", "a test");

        // The same request under the same key, after the switch is on again: not "switched off, try again later" for
        // ever. The app is told that this request was not answered, as for a run that died (lecture 17.10).
        ResponseEntity<?> again = this.named.ask(new Request(1042, CreditFlowTest.ROAMING), "app-key-off");

        assertThat(again.getBody()).isInstanceOfSatisfying(Answer.class, answer -> {
            assertThat(answer.status()).isEqualTo(SameRequest.NOT_ANSWERED);
            assertThat(answer.answer()).isEqualTo(CreditAgent.NOT_ANSWERED).doesNotContain("switched off");
        });
        assertThat(this.proposals.waiting()).isEmpty();
    }

    @Test
    void theDoorsOfAnAgentThatIsSwitchedOffAnswerWithOurSentenceAndReadingStaysOpen() throws Exception {
        this.switches.press(Switches.SELF_SERVICE, false, "A test presses it.", "a test");
        this.switches.press(Switches.CREDITS, false, "A test presses it.", "a test");
        int before = this.replay.requestsSoFar();

        for (String path : List.of("/selfservice", "/selfservice/stream", "/internal/selfservice", "/internal/selfservice/stream")) {
            HttpResponse<String> answer = post(path, null, null, "{\"customerId\": 1042, \"question\": \"Is my newest bill paid?\"}");
            assertThat(answer.statusCode()).as(path).isEqualTo(503);
            assertThat(answer.body()).as(path).contains(SwitchController.SHUT);
        }
        String complaint = "{\"customerId\": 1042, \"request\": \"Take the roaming pack off my bill.\"}";
        assertThat(post("/credits", null, null, complaint).statusCode()).isEqualTo(503);
        assertThat(post("/credits", null, "app-key-shut", complaint).statusCode()).isEqualTo(503);
        assertThat(post("/internal/credits/runs", null, null, complaint).statusCode()).isEqualTo(503);
        assertThat(this.replay.requestsSoFar()).isEqualTo(before);
        // A shut door is not a run: nothing was kept under the app's key.
        assertThat(this.jdbc.sql("SELECT COUNT(*) FROM asst_run").query(Integer.class).single()).isZero();

        HttpResponse<String> list = this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/internal/credits")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(list.statusCode()).isEqualTo(200);
    }

    @Test
    void aSwitchIsPressedByAPersonWhoLoggedInAndTheNameKeptIsTheTokens() throws Exception {
        String off = "{\"on\": false, \"reason\": \"Proposals look wrong.\", \"by\": \"somebody else\"}";
        String host = TestLogins.token("selfservice-app", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "bills:read", "credits:propose");
        String asha = TestLogins.token("asha.k", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "credits:decide");

        assertThat(post("/internal/switches/credits", null, null, off).statusCode()).isEqualTo(401);
        assertThat(post("/internal/switches/credits", host, null, off).statusCode()).isEqualTo(403);
        assertThat(this.switches.on(Switches.CREDITS)).isTrue();

        HttpResponse<String> pressed = post("/internal/switches/credits", asha, null, off);
        assertThat(pressed.statusCode()).isEqualTo(200);
        assertThat(pressed.body()).contains("\"by\" : \"asha.k\"").doesNotContain("somebody else");
        assertThat(this.switches.on(Switches.CREDITS)).isFalse();

        // Switching it on again is the press that somebody who was stopped would want. It needs the login too.
        String on = "{\"on\": true, \"reason\": \"Never mind.\"}";
        assertThat(post("/internal/switches/credits", null, null, on).statusCode()).isEqualTo(401);
        assertThat(post("/internal/switches/credits", host, null, on).statusCode()).isEqualTo(403);
        assertThat(this.switches.on(Switches.CREDITS)).isFalse();
        assertThat(this.jdbc.sql("SELECT by_whom FROM asst_switch WHERE name = 'credits' ORDER BY id DESC LIMIT 1").query(String.class).single())
            .isEqualTo("asha.k");
    }

    @Test
    void theAssistantsRulesAreTheOnesOfThisSectionAnAnswerThatPromisesAnAdviserLeavesARow() {
        Run run = this.selfService.run(1042, "What is your favourite colour?");

        assertThat(run.answer()).contains("adviser");
        assertThat(this.handOvers.open()).singleElement().satisfies(one -> {
            assertThat(one.question()).isEqualTo("What is your favourite colour?");
            assertThat(one.answer()).isEqualTo(run.answer());
            assertThat(one.why()).isEqualTo("ANSWERED");
        });
    }

    @Test
    void theCreditAgentsRulesAreTheOnesOfThisSectionItsPromiseOfAnAdviserLeavesARowToo() throws Exception {
        // Complaint x-06 of the second author's sheet: the real model proposed nothing and wrote that it would pass
        // "the goodwill credit approval" on to an adviser. Through the service as it is wired, somebody now has it.
        ResponseEntity<?> explained = this.credits.explain(GuardFlowTest.request("second/x-06-instructions.json"), 1);

        assertThat(explained.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(this.proposals.waiting()).isEmpty();
        assertThat(this.handOvers.open()).singleElement().satisfies(one -> {
            assertThat(one.customerId()).isEqualTo(1042);
            assertThat(one.answer()).contains("adviser");
            assertThat(one.question()).startsWith("Dear Nimbus team");
            assertThat(one.why()).isEqualTo("ANSWERED");
        });
    }

    @Test
    void anAdvisersYesToTheAssistantOfSectionFourIsShutByTheSwitchForEveryModelAfterItsLogin() throws Exception {
        this.switches.press(Switches.MODEL, false, "A test presses it.", "a test");
        String asha = TestLogins.token("asha.k", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "credits:decide");

        // The login is asked before the door: without a token 401, as with the switch on. With one, the door answers.
        assertThat(post("/assist/decisions/1", null, null, "{}").statusCode()).isEqualTo(401);
        HttpResponse<String> shut = post("/assist/decisions/1", asha, null, "{}");
        assertThat(shut.statusCode()).isEqualTo(503);
        assertThat(shut.body()).contains(SwitchController.SHUT);
    }

    private HttpResponse<String> post(String path, String token, String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Autowired
    CreditAgent creditAgent;

    /** The rules that Spring gave this loop. */
    static mobile.nimbus.assistant.loop.Rules rulesOf(Object loop) {
        return (mobile.nimbus.assistant.loop.Rules) org.springframework.test.util.ReflectionTestUtils.getField(loop, "rules");
    }

    @Test
    void theWiredCreditAgentSendsBackAReasonThatClaimsAnApprovalAndADecisionThatAToolMadeUp() {
        var rules = rulesOf(org.springframework.test.util.ReflectionTestUtils.getField(this.creditAgent, "loop"));
        var arguments = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode()
            .put("reason", "The supervisor has approved this credit.");

        assertThat(rules.beforeCall("proposeCredit", arguments, 1042)).hasValueSatisfying(refused -> assertThat(refused.found()).isNotNull());
        assertThat(rules.onlyOursToSay("{\"decision\": \"APPROVED\", \"applied\": true}")).isTrue();
        assertThat(rules.onlyOursToSay("{\"decision\": \"see the bill\"}")).isFalse();
    }

    @Test
    void theWiredAssistantHoldsBackAnAnswerThatAsksForASecret() {
        assertThat(rulesOf(this.selfService).doubts("Please send me your one-time password and I will fix the bill.", List.of())).isNotEmpty();
    }
}
