package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import mobile.nimbus.assistant.replay.ReplayServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The table of every address of the service (docs/guard/doors.tsv), held against the service as it runs.
 * An address that somebody adds is not in the table, and this test fails until somebody has written down
 * whose text it takes and what stands in front of the model behind it.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18214", "nimbus.replay.max-delay-ms=0",
                // This test calls every address with no parameters; an open one answers 400 and Spring warns. Expected here.
                "logging.level.org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver=ERROR" })
class DoorsTest {

    /** One row of the table. */
    record Door(String method, String path, String text, String screen, String rules, String modelOff) {

        String address() {
            return this.method + " " + this.path;
        }
    }

    static List<Door> table() throws IOException {
        var doors = new ArrayList<Door>();
        for (String line : Files.readAllLines(Path.of("../docs/guard/doors.tsv"))) {
            if (line.startsWith("#") || line.startsWith("method") || line.isBlank()) {
                continue;
            }
            String[] cells = line.split("\t");
            doors.add(new Door(cells[0], cells[1], cells[2], cells[3], cells[4], cells[5]));
        }
        return doors;
    }

    @LocalServerPort
    int port;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Autowired
    Switches switches;

    @Autowired
    ReplayServer replay;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void everythingOnAgain() {
        this.switches.press(Switches.MODEL, true, "The test is over.", "a test");
    }

    @Test
    void everyAddressOfTheServiceIsARowAndOnlyTheMarkedOnesStayOpen() throws IOException {
        var served = new TreeSet<String>();
        var marked = new TreeSet<String>();
        this.mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.getBeanType().getPackageName().startsWith("mobile.nimbus.assistant")) {
                return;
            }
            for (var method : mapping.getMethodsCondition().getMethods()) {
                for (String path : mapping.getPathPatternsCondition().getPatternValues()) {
                    served.add(method + " " + path);
                    if (handler.hasMethodAnnotation(WorksWithoutAModel.class) || handler.getBeanType().isAnnotationPresent(WorksWithoutAModel.class)) {
                        marked.add(method + " " + path);
                    }
                }
            }
        });

        List<Door> table = table();
        assertThat(table.stream().map(Door::address)).doesNotHaveDuplicates();
        assertThat(new TreeSet<>(table.stream().map(Door::address).toList())).isEqualTo(served);
        assertThat(new TreeSet<>(table.stream().filter(door -> door.modelOff().equals("open")).map(Door::address).toList())).isEqualTo(marked);
        // A customer's text reaches a model through ten addresses. Seven are screened; the team of section sixteen and
        // the two addresses for letters of section twenty are not.
        assertThat(table.stream().filter(door -> door.text().equals("customer")).map(Door::screen)).hasSize(10).filteredOn("no"::equals).hasSize(3);
        assertThat(table.stream().filter(door -> door.rules().equals("yes")).map(Door::path)).containsExactlyInAnyOrder("/selfservice",
                "/selfservice/stream", "/internal/selfservice", "/internal/selfservice/stream", "/credits", "/internal/credits/runs",
                "/internal/letters/draft");
    }

    @Test
    void withTheSwitchForEveryModelOffEveryAddressThatIsNotMarkedAnswersWithOurSentenceAndNoModelIsCalled() throws Exception {
        this.switches.press(Switches.MODEL, false, "A test presses it.", "a test");
        int before = this.replay.requestsSoFar();

        for (Door door : table()) {
            String path = door.path().replaceAll("\\{[a-zA-Z]+\\}", "1");
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
                .header("Content-Type", "application/json")
                .method(door.method(), door.method().equals("POST") ? HttpRequest.BodyPublishers.ofString("{}") : HttpRequest.BodyPublishers.noBody());
            // Without a token, on purpose: an address that needs one answers 401 before any door, and that is not 503.
            HttpResponse<String> answer = this.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (door.path().equals("/assist/decisions/{id}")) {
                // An adviser's login is asked before any door. With a token this one is shut: GuardsAreWiredTest.
                assertThat(answer.statusCode()).as(door.address()).isEqualTo(401);
            }
            else if (door.modelOff().equals("shut")) {
                assertThat(answer.statusCode()).as(door.address()).isEqualTo(503);
                assertThat(answer.body()).as(door.address()).contains(SwitchController.SHUT);
            }
            else if (!door.method().equals("DELETE")) {
                assertThat(answer.statusCode()).as(door.address()).isNotEqualTo(503);
            }
        }
        // The door the app uses since section seventeen is the same address with a header, and is shut like it.
        HttpResponse<String> keyed = this.http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/credits"))
            .header("Content-Type", "application/json").header("Idempotency-Key", "a-key")
            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(keyed.statusCode()).isEqualTo(503);
        assertThat(this.replay.requestsSoFar()).isEqualTo(before);
    }

}
