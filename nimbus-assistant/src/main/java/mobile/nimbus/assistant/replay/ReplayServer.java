package mobile.nimbus.assistant.replay;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A small HTTP server that sits where the model provider would be.
 *
 * In replay mode it answers each request from a recording and never touches the network. In
 * record mode it forwards the request to the provider, saves the answer as a recording, and
 * passes the answer back. The API key travels in the Authorization header and is never saved.
 */
@Component
@ConditionalOnExpression("'${nimbus.replay.mode:off}' != 'off'")
public class ReplayServer implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ReplayServer.class);

    record Recording(String file, JsonNode request, int status, JsonNode body) {
    }

    private final ReplayProperties properties;

    private final JsonMapper json = JsonMapper.builder().build();

    private final Map<String, Recording> recordings = new ConcurrentHashMap<>();

    private final HttpClient upstream = HttpClient.newHttpClient();

    private final HttpServer server;

    public ReplayServer(ReplayProperties properties) throws IOException {
        this.properties = properties;
        loadRecordings();
        this.server = HttpServer.create(new InetSocketAddress("localhost", properties.port()), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.start();
        log.info("Replay server on port {} in {} mode with {} recordings", properties.port(), properties.mode(),
                this.recordings.size());
    }

    @Override
    public void destroy() {
        this.server.stop(0);
    }

    private void loadRecordings() throws IOException {
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath*:replay/*.json")) {
            JsonNode file = this.json.readTree(resource.getContentAsByteArray());
            JsonNode request = file.get("request");
            this.recordings.put(RequestKey.of(file.get("path").asString(), request), new Recording(
                    resource.getFilename(), request, file.get("response").get("status").asInt(),
                    file.get("response").get("body")));
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            JsonNode request = this.json.readTree(exchange.getRequestBody().readAllBytes());
            String key = RequestKey.of(path, request);
            if ("record".equals(this.properties.mode())) {
                record(exchange, path, request, key);
            }
            else {
                replay(exchange, request, key);
            }
        }
        catch (RuntimeException | InterruptedException ex) {
            log.error("Replay server failed", ex);
            respond(exchange, 500, error("replay_error", String.valueOf(ex.getMessage())));
        }
    }

    private void replay(HttpExchange exchange, JsonNode request, String key) throws IOException {
        Recording recording = this.recordings.get(key);
        if (recording != null) {
            log.info("REPLAY HIT  {} <- {}", key, recording.file());
            respond(exchange, recording.status(), recording.body());
            return;
        }
        String message = "Replay miss. No recording matches this request (key " + key + "). " + nearest(request);
        log.warn("REPLAY MISS {}\n{}", key, message);
        respond(exchange, 404, error("replay_miss", message));
    }

    /** Explains a miss by naming the recording that came closest and the first place it differs. */
    private String nearest(JsonNode request) {
        record Candidate(Recording recording, List<String> differences, int sharedPrefix) {
        }
        String received = RequestKey.canonical(request);
        return this.recordings.values()
            .stream()
            .map(recording -> new Candidate(recording, RequestKey.differences(recording.request(), request),
                    RequestKey.sharedPrefix(RequestKey.canonical(recording.request()), received)))
            .min(Comparator.comparingInt((Candidate candidate) -> candidate.differences().size())
                .thenComparingInt(candidate -> -candidate.sharedPrefix()))
            .map(closest -> "Closest recording: " + closest.recording().file() + ". It differs in "
                    + closest.differences().size() + " place(s). First difference at "
                    + closest.differences().getFirst())
            .orElse("There are no recordings on the classpath at all.");
    }

    private void record(HttpExchange exchange, String path, JsonNode request, String key)
            throws IOException, InterruptedException {
        var forward = HttpRequest.newBuilder(URI.create(this.properties.upstream() + path))
            .header("Content-Type", "application/json")
            .header("Authorization", exchange.getRequestHeaders().getFirst("Authorization"))
            .POST(HttpRequest.BodyPublishers.ofString(request.toString()))
            .build();
        HttpResponse<String> answer = this.upstream.send(forward, HttpResponse.BodyHandlers.ofString());
        JsonNode body = this.json.readTree(answer.body());
        if (answer.statusCode() == 200) {
            String file = save(path, request, key, answer.statusCode(), body);
            log.info("RECORDED    {} -> {}", key, file);
        }
        else {
            log.warn("NOT RECORDED {} because the provider answered {}: {}", key, answer.statusCode(), answer.body());
        }
        respond(exchange, answer.statusCode(), body);
    }

    private String save(String path, JsonNode request, String key, int status, JsonNode body) throws IOException {
        Path dir = Path.of(this.properties.dir());
        Files.createDirectories(dir);
        Recording existing = this.recordings.get(key);
        String file;
        if (existing != null) {
            file = existing.file();
        }
        else {
            long sameLabel;
            try (var files = Files.list(dir)) {
                sameLabel = files.filter(f -> f.getFileName().toString().startsWith(this.properties.label() + "-"))
                    .count();
            }
            catch (UncheckedIOException ex) {
                throw ex.getCause();
            }
            file = "%s-%02d-%s.json".formatted(this.properties.label(), sameLabel + 1, key);
        }
        ObjectNode recording = this.json.createObjectNode();
        recording.put("path", path);
        recording.set("request", request);
        ObjectNode response = recording.putObject("response");
        response.put("status", status);
        response.set("body", body);
        Files.writeString(dir.resolve(file), this.json.writerWithDefaultPrettyPrinter().writeValueAsString(recording)
                + "\n");
        this.recordings.put(key, new Recording(file, request, status, body));
        return file;
    }

    private ObjectNode error(String type, String message) {
        ObjectNode root = this.json.createObjectNode();
        ObjectNode error = root.putObject("error");
        error.put("message", message);
        error.put("type", type);
        error.put("code", type);
        return root;
    }

    private void respond(HttpExchange exchange, int status, JsonNode body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
