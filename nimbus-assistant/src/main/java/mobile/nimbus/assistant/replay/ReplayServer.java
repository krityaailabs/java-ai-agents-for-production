package mobile.nimbus.assistant.replay;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A small HTTP server that sits where the model provider would be.
 *
 * In replay mode it answers each request from a recording and never touches the network. In
 * record mode it forwards the request to the provider, saves the answer as a recording, and
 * passes the answer back. The API key travels in the Authorization header and is never saved.
 *
 * One request can have several recordings, called takes, because a model does not have to
 * give the same answer twice. A normal call gets take 1.
 *
 * A request body that is not valid JSON is still a request. It is recorded and matched as
 * text, so that a provider's answer to a malformed request can be replayed too.
 */
@Component
@ConditionalOnExpression("'${nimbus.replay.mode:off}' != 'off'")
public class ReplayServer implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ReplayServer.class);

    /** Provider answers that say something about the caller's account, not about the request. */
    private static final Set<Integer> NEVER_RECORDED = Set.of(401, 403, 429);

    record Recording(String file, JsonNode request, int status, JsonNode body, long elapsedMs) {
    }

    private final ReplayProperties properties;

    private final JsonMapper json = JsonMapper.builder().build();

    private final Map<String, List<Recording>> recordings = new ConcurrentHashMap<>();

    private final HttpClient upstream = HttpClient.newHttpClient();

    private final HttpServer server;

    private volatile int take = 1;

    private volatile boolean recordedSpeed = false;

    private final AtomicInteger recordedSpeedScopes = new AtomicInteger();

    public ReplayServer(ReplayProperties properties) throws IOException {
        this.properties = properties;
        loadRecordings();
        this.server = HttpServer.create(new InetSocketAddress("localhost", properties.port()), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.start();
        log.info("Replay server on port {} in {} mode with {} recordings", properties.port(), properties.mode(),
                this.recordings.values().stream().mapToInt(List::size).sum());
    }

    @Override
    public void destroy() {
        this.server.stop(0);
    }

    /**
     * Runs one model call against a chosen take. With recordedSpeed, replay waits as long as the
     * real call took when it was recorded. Meant for experiments, which make their calls one at
     * a time.
     */
    public <T> T withTake(int take, boolean recordedSpeed, Supplier<T> call) {
        this.take = take;
        this.recordedSpeed = recordedSpeed;
        try {
            return call.get();
        }
        finally {
            this.take = 1;
            this.recordedSpeed = false;
        }
    }

    /**
     * Runs a piece of work with every replayed call inside it waiting as long as the real call
     * took. Unlike withTake, this is safe when the work makes its calls in parallel.
     */
    public <T> T atRecordedSpeed(Supplier<T> work) {
        this.recordedSpeedScopes.incrementAndGet();
        try {
            return work.get();
        }
        finally {
            this.recordedSpeedScopes.decrementAndGet();
        }
    }

    private void loadRecordings() throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:replay/*.json");
        Arrays.sort(files, Comparator.comparing(Resource::getFilename));
        for (Resource resource : files) {
            JsonNode file = this.json.readTree(resource.getContentAsByteArray());
            JsonNode request = file.get("request");
            JsonNode response = file.get("response");
            long elapsedMs = response.has("elapsedMs") ? response.get("elapsedMs").asLong() : 0;
            String path = file.get("path").asString();
            String key = request != null ? RequestKey.of(path, request)
                    : RequestKey.ofText(path, file.get("requestText").asString());
            this.recordings.computeIfAbsent(key, k -> new ArrayList<>())
                .add(new Recording(resource.getFilename(), request, response.get("status").asInt(),
                        response.get("body"), elapsedMs));
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String text = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode request = parse(text);
            String key = request != null ? RequestKey.of(path, request) : RequestKey.ofText(path, text);
            if ("record".equals(this.properties.mode())) {
                record(exchange, path, text, request, key);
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

    /** The body as JSON, or null when it is not valid JSON. */
    private JsonNode parse(String text) {
        try {
            return this.json.readTree(text);
        }
        catch (JacksonException ex) {
            return null;
        }
    }

    private void replay(HttpExchange exchange, JsonNode request, String key) throws IOException, InterruptedException {
        List<Recording> takes = this.recordings.get(key);
        if (takes != null) {
            Recording recording = takes.get((this.take - 1) % takes.size());
            log.info("REPLAY HIT  {} <- {}", key, recording.file());
            if (this.recordedSpeed || this.recordedSpeedScopes.get() > 0) {
                Thread.sleep(Math.min(recording.elapsedMs(), this.properties.maxDelayMs()));
            }
            respond(exchange, recording.status(), recording.body());
            return;
        }
        String message = "Replay miss. No recording matches this request (key " + key + "). "
                + (request != null ? nearest(request) : "The request body is not valid JSON.");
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
            .map(List::getFirst)
            .filter(recording -> recording.request() != null)
            .map(recording -> new Candidate(recording, RequestKey.differences(recording.request(), request),
                    RequestKey.sharedPrefix(RequestKey.canonical(recording.request()), received)))
            .min(Comparator.comparingInt((Candidate candidate) -> candidate.differences().size())
                .thenComparingInt(candidate -> -candidate.sharedPrefix()))
            .map(closest -> "Closest recording: " + closest.recording().file() + ". It differs in "
                    + closest.differences().size() + " place(s). First difference at "
                    + closest.differences().getFirst())
            .orElse("There are no recordings on the classpath at all.");
    }

    private void record(HttpExchange exchange, String path, String text, JsonNode request, String key)
            throws IOException, InterruptedException {
        var forward = HttpRequest.newBuilder(URI.create(this.properties.upstream() + path))
            .header("Content-Type", "application/json")
            .header("Authorization", exchange.getRequestHeaders().getFirst("Authorization"))
            .POST(HttpRequest.BodyPublishers.ofString(text))
            .build();
        long started = System.nanoTime();
        HttpResponse<String> answer = this.upstream.send(forward, HttpResponse.BodyHandlers.ofString());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        JsonNode body = this.json.readTree(answer.body());
        if (answer.statusCode() >= 500 || NEVER_RECORDED.contains(answer.statusCode())) {
            log.warn("NOT RECORDED {} because the provider answered {}: {}", key, answer.statusCode(), answer.body());
        }
        else {
            String file = save(path, text, request, key, answer.statusCode(), body, elapsedMs);
            log.info("RECORDED    {} -> {} (status {}, {} ms)", key, file, answer.statusCode(), elapsedMs);
        }
        respond(exchange, answer.statusCode(), body);
    }

    private String save(String path, String text, JsonNode request, String key, int status, JsonNode body,
            long elapsedMs)
            throws IOException {
        Path dir = Path.of(this.properties.dir());
        Files.createDirectories(dir);
        List<Recording> takes = this.recordings.computeIfAbsent(key, k -> new ArrayList<>());
        int slot = Math.min(this.take, takes.size() + 1) - 1;
        String file;
        if (slot < takes.size()) {
            file = takes.get(slot).file();
        }
        else {
            long sameLabel;
            try (var files = Files.list(dir)) {
                sameLabel = files.filter(f -> f.getFileName().toString().startsWith(this.properties.label() + "-"))
                    .count();
            }
            file = "%s-%02d-%s.json".formatted(this.properties.label(), sameLabel + 1, key);
        }
        ObjectNode recording = this.json.createObjectNode();
        recording.put("path", path);
        if (request != null) {
            recording.set("request", request);
        }
        else {
            recording.put("requestText", text);
        }
        ObjectNode response = recording.putObject("response");
        response.put("status", status);
        response.put("elapsedMs", elapsedMs);
        response.set("body", body);
        Files.writeString(dir.resolve(file), this.json.writerWithDefaultPrettyPrinter().writeValueAsString(recording)
                + "\n");
        Recording saved = new Recording(file, request, status, body, elapsedMs);
        if (slot < takes.size()) {
            takes.set(slot, saved);
        }
        else {
            takes.add(saved);
        }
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
        // Indented, as the provider sends it, so that a body printed as it arrived can be read.
        byte[] bytes = this.json.writerWithDefaultPrettyPrinter().writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
