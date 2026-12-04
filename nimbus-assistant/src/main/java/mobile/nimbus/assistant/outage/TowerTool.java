package mobile.nimbus.assistant.outage;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.Tool;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The outage agent's one tool: what the network team knows about a tower. One instance for each
 * assessment, so that it can keep what it returned, and the answer can be checked against that.
 * It is not a Spring bean on purpose: a bean of type Tool would be offered to the self-service
 * assistant as well.
 */
final class TowerTool implements Tool {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Pattern TOWER_ID = Pattern.compile("T-[0-9]{4}");

    private final HttpClient http;

    private final String networkUrl;

    /** What the tool returned in this assessment, by tower. Branches of one reply may write at the same time. */
    private final Map<String, JsonNode> seen = new ConcurrentHashMap<>();

    TowerTool(HttpClient http, String networkUrl) {
        this.http = http;
        this.networkUrl = networkUrl;
    }

    @Override
    public String name() {
        return "towerStatus";
    }

    @Override
    public String description() {
        return "What the network team knows about one tower: its area, how many lines it serves, planned work, "
                + "neighbouring towers that are down, and the engineers' field note.";
    }

    @Override
    public String parameters() {
        return """
                {"type":"object","properties":{"towerId":{"type":"string","description":"The tower's id, for example T-4117"}},\
                "required":["towerId"],"additionalProperties":false}""";
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        String towerId = arguments.path("towerId").asString("");
        if (!TOWER_ID.matcher(towerId).matches()) {
            throw new ToolRefusal("A tower id looks like T-4117.");
        }
        HttpResponse<String> response;
        try {
            response = this.http.send(HttpRequest.newBuilder(URI.create(this.networkUrl + "/towers/" + towerId))
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build(), HttpResponse.BodyHandlers.ofString());
        }
        catch (IOException failed) {
            throw new IllegalStateException("the network team's service did not answer", failed);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", interrupted);
        }
        if (response.statusCode() == 404) {
            throw new ToolRefusal("There is no tower " + towerId + ".");
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("the network team's service answered " + response.statusCode());
        }
        this.seen.put(towerId, JSON.readTree(response.body()));
        return response.body();
    }

    /** What the tool returned for a tower in this assessment, or null when the model never asked for it. */
    JsonNode seen(String towerId) {
        return this.seen.get(towerId);
    }
}
