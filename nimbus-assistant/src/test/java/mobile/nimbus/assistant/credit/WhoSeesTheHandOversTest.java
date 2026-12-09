package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;

import mobile.nimbus.assistant.guard.HandOvers;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.Rules.Leaving;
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
 * The questions that were passed on to an adviser, over HTTP as the advisers' screen calls the service. The list
 * holds what customers wrote, so only an adviser's token reads it; and the name on a closed one is the token's.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18212", "nimbus.replay.max-delay-ms=0" })
class WhoSeesTheHandOversTest {

    @DynamicPropertySource
    static void theTokensAreTheTests(DynamicPropertyRegistry properties) {
        TestLogins.trustedBy(properties);
    }

    @LocalServerPort
    int port;

    @Autowired
    HandOvers handOvers;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    private long id;

    @BeforeEach
    void oneQuestionWaits() {
        this.jdbc.sql("DELETE FROM asst_handover").update();
        this.handOvers.kept(new Leaving("run-41", 1042, "Why is my bill higher this month?",
                "I can't check that here. I'll pass this on to an adviser.", StopReason.ANSWERED));
        this.id = this.handOvers.open().getFirst().id();
    }

    @Test
    void withoutATokenNobodyReadsTheListOrClosesAnything() throws Exception {
        assertThat(get("/internal/handovers", null).statusCode()).isEqualTo(401);
        assertThat(close(null, "{\"note\": \"Done.\"}").statusCode()).isEqualTo(401);
        assertThat(this.handOvers.open()).hasSize(1);
    }

    @Test
    void theModelsHostHasATokenButNotTheScopeAndIsForbidden() throws Exception {
        String host = TestLogins.token("selfservice-app", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300),
                "bills:read", "credits:propose");

        assertThat(get("/internal/handovers", host).statusCode()).isEqualTo(403);
        assertThat(close(host, "{\"note\": \"Done.\"}").statusCode()).isEqualTo(403);
        assertThat(this.handOvers.open()).hasSize(1);
    }

    @Test
    void anAdviserReadsTheListAndClosesOneUnderTheNameOfTheToken() throws Exception {
        String asha = TestLogins.token("asha.k", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "credits:decide");
        String ravi = TestLogins.token("ravi.m", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "credits:decide");

        HttpResponse<String> list = get("/internal/handovers", asha);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("\"runId\" : \"run-41\"", "Why is my bill higher this month?", "\"status\" : \"OPEN\"");

        // A name in the request is not a name: the body has no field for it, and one that is sent is not read.
        HttpResponse<String> closed = close(asha, "{\"note\": \"Called the customer; the roaming pack explains it.\", \"by\": \"somebody else\"}");
        assertThat(closed.statusCode()).isEqualTo(200);
        assertThat(closed.body()).contains("\"closedBy\" : \"asha.k\"", "\"status\" : \"CLOSED\"").doesNotContain("somebody else");

        // A second adviser is told that it is closed, and by whom. Nothing changes.
        HttpResponse<String> again = close(ravi, "{\"note\": \"Mine.\"}");
        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(again.body()).contains("\"closedBy\" : \"asha.k\"");
        assertThat(get("/internal/handovers", ravi).body()).doesNotContain("run-41");
        assertThat(this.handOvers.open()).isEmpty();
    }

    @Test
    void aClosureWithoutANoteOrForAQuestionThatIsNotThereIsRefused() throws Exception {
        String asha = TestLogins.token("asha.k", TestLogins.THIS_SERVICE, Instant.now().plusSeconds(300), "credits:decide");

        assertThat(close(asha, "{\"note\": \" \"}").statusCode()).isEqualTo(422);
        assertThat(post("/internal/handovers/999999/closure", asha, "{\"note\": \"Done.\"}").statusCode()).isEqualTo(404);
        assertThat(this.handOvers.open()).hasSize(1);
    }

    private HttpResponse<String> close(String token, String body) throws Exception {
        return post("/internal/handovers/" + this.id + "/closure", token, body);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path)).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

}
