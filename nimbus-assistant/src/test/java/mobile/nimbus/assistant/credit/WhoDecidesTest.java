package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import mobile.nimbus.assistant.credit.CreditController.Request;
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
 * Who may decide on a credit, tried over HTTP as the advisers' screen calls the service. Only an
 * adviser's token with the scope for deciding gets a decision written, and the name written down
 * is the token's, never one from the request.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18152", "nimbus.replay.max-delay-ms=0" })
class WhoDecidesTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    static final String ROAMING = "I was charged for an international roaming pack on my last bill, but I did not travel. "
            + "Please take it off.";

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

    @Autowired
    CreditController credits;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    private String reference;

    @BeforeEach
    void oneProposalWaits() {
        TOOLS.calls.clear();
        this.jdbc.sql("DELETE FROM asst_credit_audit").update();
        this.jdbc.sql("DELETE FROM asst_credit").update();
        this.reference = this.credits.ask(new Request(1042, ROAMING)).getBody().reference();
    }

    @Test
    void withoutATokenNobodyDecidesAndTheRefusalSaysWhatIsMissing() throws Exception {
        HttpResponse<String> answer = decide(null, "{\"approve\": true, \"by\": \"anyone at all\"}");

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).startsWith("Bearer");
        assertThat(answer.headers().firstValue("Set-Cookie")).isEmpty();
        assertNothingDecided();
    }

    @Test
    void aSignedTokenForThisServiceWithoutTheScopeIsForbidden() throws Exception {
        String host = TestLogins.token("selfservice-app", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300),
                "bills:read", "credits:propose");

        HttpResponse<String> answer = decide(host, "{\"approve\": true}");

        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).contains("insufficient_scope");
        assertNothingDecided();
    }

    @Test
    void anAdvisersTokenForAnotherServerFromAnotherIssuerOrPastItsTimeIsNoTokenHere() throws Exception {
        String elsewhere = TestLogins.token("asha.k", "http://localhost:8085/mcp", Instant.now().plusSeconds(300), "credits:decide");
        // Signed with the key the service trusts, but it says that another server issued it.
        String foreign = TestLogins.token("http://localhost:9001", "asha.k", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300),
                "credits:decide");
        // Two minutes: the check allows a clock that is one minute out.
        String old = TestLogins.token("asha.k", TestLogins.THIS_SERVICE, Instant.now().minusSeconds(120), "credits:decide");

        assertThat(decide(elsewhere, "{\"approve\": true}").statusCode()).isEqualTo(401);
        assertThat(decide(foreign, "{\"approve\": true}").statusCode()).isEqualTo(401);
        assertThat(decide(old, "{\"approve\": true}").statusCode()).isEqualTo(401);
        assertNothingDecided();
    }

    @Test
    void aTokenChangedAfterItWasSignedIsNoTokenHere() throws Exception {
        // The model's host's own token, signed, with the scope for deciding written into it afterwards.
        String[] parts = TestLogins.token("selfservice-app", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300),
                "bills:read", "credits:propose").split("\\.");
        String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
            .replace("\"credits:propose\"", "\"credits:decide\"");
        String changed = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        HttpResponse<String> answer = decide(changed, "{\"approve\": true}");

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(answer.headers().firstValue("WWW-Authenticate").orElse("")).contains("invalid_token");
        assertNothingDecided();
    }

    @Test
    void anAdviserCannotDecideInSomebodyElsesName() throws Exception {
        HttpResponse<String> answer = decide(adviser("asha.k"), "{\"approve\": true, \"by\": \"ravi.m\"}");

        assertThat(answer.statusCode()).isEqualTo(422);
        assertThat(answer.body()).contains("Who decides is the adviser who logged in. Leave out \\\"by\\\".");
        assertNothingDecided();
    }

    @Test
    void theAdviserWhoLoggedInIsWhoDecidedInTheAnswerInWhatGoesToTheToolsServerAndInTheTrail() throws Exception {
        HttpResponse<String> answer = decide(adviser("ravi.m"), "{\"approve\": true}");

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"status\" : \"APPLIED\"", "\"decidedBy\" : \"ravi.m\"");
        assertThat(TOOLS.calls.stream().filter(call -> call.path("name").asString().equals("applyCredit")))
            .singleElement()
            .satisfies(call -> assertThat(call.path("_meta").path("mobile.nimbus/approvedBy").asString()).isEqualTo("ravi.m"));
        CreditAudit.Entry decided = this.credits.story(this.reference).getBody().trail().get(1);
        assertThat(decided.event()).isEqualTo("DECIDED");
        assertThat(decided.actor()).isEqualTo("ravi.m");
        assertThat(decided.detail()).contains("the login in a token from http://localhost:9000, scope credits:decide");
    }

    @Test
    void aLoginTooLongForBillingsRowIsRefusedBeforeAnythingIsDecided() throws Exception {
        // Incident 10 of section 25. Billing's row has 80 characters for "credit-desk for " and the login.
        String login = "lakshminarasimhan.venkatasubramanian.raghavendraprasad.srinivasan";
        assertThat(login).hasSize(65);

        HttpResponse<String> answer = decide(adviser(login), "{\"approve\": true}");

        assertThat(answer.statusCode()).as("the decision of an adviser whose login billing cannot store").isEqualTo(422);
        assertNothingDecided();
    }

    @Test
    void theYesToAToolCallOfSectionFourNeedsTheSameLogin() throws Exception {
        String host = TestLogins.token("selfservice-app", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "bills:read");

        assertThat(post("/assist/decisions/no-such-id", null, "{\"allow\": true}").statusCode()).isEqualTo(401);
        assertThat(post("/assist/decisions/no-such-id", host, "{\"allow\": true}").statusCode()).isEqualTo(403);
        // With the adviser's token the request gets through to the controller of section 4, which answers
        // 404 with no body: nothing waits under this id. An address with no controller would have a body.
        HttpResponse<String> through = post("/assist/decisions/no-such-id", adviser("asha.k"), "{\"allow\": true}");
        assertThat(through.statusCode()).isEqualTo(404);
        assertThat(through.body()).isEmpty();
        assertThat(post("/assist/decisions/no-such-id/more", adviser("asha.k"), "{\"allow\": true}").body()).isNotEmpty();
    }

    private void assertNothingDecided() {
        assertThat(this.credits.story(this.reference).getBody().credit().status()).isEqualTo(Credits.WAITING);
        assertThat(this.credits.story(this.reference).getBody().trail()).extracting(CreditAudit.Entry::event).containsExactly("PROPOSED");
        assertThat(TOOLS.calls.stream().filter(call -> call.path("name").asString().equals("applyCredit"))).isEmpty();
    }

    private static String adviser(String login) {
        return TestLogins.token(login, TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "credits:decide");
    }

    private HttpResponse<String> decide(String token, String body) throws Exception {
        return post("/internal/credits/" + this.reference + "/decision", token, body);
    }

    private HttpResponse<String> post(String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest
            .newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
