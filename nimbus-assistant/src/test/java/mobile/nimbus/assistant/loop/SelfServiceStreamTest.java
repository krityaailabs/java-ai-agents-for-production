package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The two streams of the self-service assistant, read over HTTP as the app and an operator
 * would read them. The model's replies are recordings; the tools server is the stand-in.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18142", "nimbus.replay.max-delay-ms=0" })
class SelfServiceStreamTest {

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @LocalServerPort
    int port;

    /** The lines of a stream, without the empty ones. The call returns when the server ends the stream. */
    List<String> stream(String path, String question) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"customerId\": 1042, \"question\": \"" + question + "\"}"))
            .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        // A line is a field name, a colon, and the value. The space after the colon is allowed and means nothing.
        return response.body().lines().filter(line -> !line.isBlank()).map(line -> line.replaceFirst("^([a-z]+): ", "$1:")).toList();
    }

    @Test
    void theAppIsToldThatSomethingIsBeingLookedUpAndThenTheAnswer() throws Exception {
        List<String> lines = stream("/selfservice/stream", "Is my newest bill paid?");

        assertThat(lines).hasSize(4);
        assertThat(lines.subList(0, 3)).containsExactly("event:progress", "data:Looking at your recent bills.", "event:answer");
        assertThat(lines.get(3)).startsWith("data:").contains("unpaid", "₹1,249.62");
    }

    @Test
    void theAppIsNotToldWhichToolRanWithWhichArgumentsOrWhatItReturned() throws Exception {
        List<String> lines = stream("/selfservice/stream", "Did my bill go up compared with last month?");

        // This run looked something up, had its first answer held back, and wrote a second one.
        assertThat(lines).filteredOn(line -> line.startsWith("event:"))
            .containsExactly("event:progress", "event:progress", "event:answer");
        assertThat(lines).contains("data:Checking the answer once more.");
        assertThat(String.join(" ", lines)).doesNotContain("recentBills", "count", "billId", "660.80", "no tool returned");
    }

    @Test
    void anOperatorIsToldEverythingInOrder() throws Exception {
        List<String> lines = stream("/internal/selfservice/stream", "Is my newest bill paid?");

        assertThat(lines).filteredOn(line -> line.startsWith("event:"))
            .containsExactly("event:Started", "event:ModelCalled", "event:ToolStarted", "event:ToolFinished", "event:ModelCalled",
                    "event:Stopped");
        assertThat(lines).anySatisfy(line -> assertThat(line).startsWith("data:").contains("\"name\":\"recentBills\"", "\"arguments\":\"{\\\"count\\\":1}\""));
        assertThat(lines.getLast()).contains("\"stop\":\"ANSWERED\"");
    }

}
