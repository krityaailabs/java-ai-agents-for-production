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
 * give the same answer twice. A normal call gets take 1. A recording made since section 16
 * says which take it is, and is replayed for that take only. One made before has no number,
 * and the takes of a request are then its recordings in the order of their file names.
 *
 * A request body that is not valid JSON is still a request. It is recorded and matched as
 * text, so that a provider's answer to a malformed request can be replayed too.
 *
 * A streamed answer (server-sent events) is recorded line by line with the time each line
 * arrived, and replayed at that pace, so that a stream still looks like a stream.
 */
@Component
@ConditionalOnExpression("'${nimbus.replay.mode:off}' != 'off'")
public class ReplayServer implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ReplayServer.class);

    /** Provider answers that say something about the caller's account, not about the request. */
    private static final Set<Integer> NEVER_RECORDED = Set.of(401, 403, 429);

    /** The path prefix of requests for the local model (section 24). */
    static final String LOCAL = "/local/";

    /** A Windows line ending as it appears inside a JSON string. */
    private static final String CR_LF = "\\r\\n";

    /** One line of a streamed answer and how long after the request it arrived. */
    record StreamLine(long atMs, String line) {
    }

    /**
     * events is null for an ordinary answer and holds the lines of a streamed one. take is the
     * take the recording was made for, or 0 for a recording that does not say.
     */
    record Recording(String file, JsonNode request, int status, JsonNode body, long elapsedMs, List<StreamLine> events,
            int take) {
    }

    private final ReplayProperties properties;

    private final JsonMapper json = JsonMapper.builder().build();

    private final Map<String, List<Recording>> recordings = new ConcurrentHashMap<>();

    private final HttpClient upstream = HttpClient.newHttpClient();

    private final HttpServer server;

    private volatile int take = 1;

    private volatile boolean recordedSpeed = false;

    private final AtomicInteger recordedSpeedScopes = new AtomicInteger();

    /** How many requests have arrived since the start: every one is a model call somebody made. */
    private final AtomicInteger requests = new AtomicInteger();

    /** How often each request has arrived, for injected faults. */
    private final Map<String, AtomicInteger> arrivals = new ConcurrentHashMap<>();

    public ReplayServer(ReplayProperties properties) throws IOException {
        this.properties = properties;
        loadRecordings();
        try {
            this.server = HttpServer.create(new InetSocketAddress("localhost", properties.port()), 0);
        }
        catch (java.net.BindException taken) {
            // Said plainly: otherwise the start fails three beans further up, at the first one that needs this server.
            throw new IllegalStateException("The replay server cannot listen on port " + properties.port()
                    + ": another program has it (often a second run of the same tests). Stop it, or set nimbus.replay.port.", taken);
        }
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

    /** The number of model calls made so far. Read it before and after a piece of work to count its calls. */
    public int requestsSoFar() {
        return this.requests.get();
    }

    /**
     * Runs one model call against a chosen take. With recordedSpeed, replay waits as long as the
     * real call took when it was recorded. Meant for experiments, which make their calls one at
     * a time. The take goes back to 1 when the call returns: a call that a run makes after that,
     * such as a specialist still working when its run's time is up, is replayed for take 1 and
     * counted in whatever runs next.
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
                        response.get("body"), elapsedMs, streamLines(response.get("events")),
                        file.has("take") ? file.get("take").asInt() : 0));
        }
    }

    private static List<StreamLine> streamLines(JsonNode events) {
        if (events == null) {
            return null;
        }
        var lines = new ArrayList<StreamLine>();
        events.forEach(event -> lines.add(new StreamLine(event.get("atMs").asLong(), event.get("line").asString())));
        return lines;
    }

    private void handle(HttpExchange exchange) throws IOException {
        this.requests.incrementAndGet();
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String text = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode request = parse(text);
            String key = request != null ? RequestKey.of(path, request) : RequestKey.ofText(path, text);
            boolean record = "record".equals(this.properties.mode());
            // Record mode records what is missing. A request that already has a recording is answered
            // from it, so a second model call that quotes the first one's ids still matches.
            List<Recording> known = this.recordings.get(key);
            if (record && !this.properties.rerecord() && known != null && chosen(known, this.take, true) != null) {
                replay(exchange, path, request, key);
            }
            else if (record && request != null && request.path("stream").asBoolean(false)) {
                recordStream(exchange, path, text, request, key);
            }
            else if (record) {
                record(exchange, path, text, request, key);
            }
            else {
                replay(exchange, path, request, key);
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

    private void replay(HttpExchange exchange, String path, JsonNode request, String key) throws IOException, InterruptedException {
        int arrival = this.arrivals.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        // An injected fault stands for the provider being down. The local model is not the provider.
        boolean chosen = !path.startsWith(LOCAL)
                && (this.properties.failOnly() == null || key.startsWith(this.properties.failOnly()));
        if (chosen && arrival <= this.properties.failFirst()) {
            int status = this.properties.failStatus() == 0 ? 503 : this.properties.failStatus();
            log.warn("INJECTED {}  {} (arrival {} of this request; not from the provider)", status, key, arrival);
            respond(exchange, status, error("injected_fault", "Injected by the replay server to practise retries."));
            return;
        }
        List<Recording> takes = this.recordings.get(key);
        if (takes != null) {
            Recording recording = chosen(takes, this.take, false);
            if (recording == null) {
                String message = "Replay miss. This request has recordings, but none for take " + this.take + " (key " + key + ").";
                log.warn("REPLAY MISS {}\n{}", key, message);
                respond(exchange, 404, error("replay_miss", message));
                return;
            }
            boolean lineEndingsDiffer = request != null && recording.request() != null
                    && request.toString().contains(CR_LF) != recording.request().toString().contains(CR_LF);
            log.info("REPLAY HIT  {} <- {}{}", key, recording.file(),
                    lineEndingsDiffer ? " (same text, different line endings)" : "");
            if (recording.events() != null) {
                replayStream(exchange, recording);
                return;
            }
            if (this.recordedSpeed || this.recordedSpeedScopes.get() > 0 || this.properties.recordedSpeed()) {
                Thread.sleep(Math.min(recording.elapsedMs(), this.properties.maxDelayMs()));
            }
            count(recording.body());
            respond(exchange, recording.status(), recording.body());
            return;
        }
        String message = "Replay miss. No recording matches this request (key " + key + "). "
                + (request != null ? nearest(request) : "The request body is not valid JSON.");
        log.warn("REPLAY MISS {}\n{}", key, message);
        respond(exchange, 404, error("replay_miss", message));
    }

    /**
     * The recording for the current take. A recording that says its take is chosen by it. With
     * none that does, the takes are the recordings in the order of their file names, and a take
     * beyond the last one starts again at the first, as it always has. With some that do, a take
     * that none of them has is one of the others only while there are enough of those; otherwise
     * there is no recording for it, and null is returned.
     *
     * @param recording true in record mode, where a take that has no recording is recorded
     */
    static Recording chosen(List<Recording> takes, int take, boolean recording) {
        List<Recording> numbered = takes.stream().filter(one -> one.take() > 0).toList();
        List<Recording> older = takes.stream().filter(one -> one.take() == 0).toList();
        for (Recording one : numbered) {
            if (one.take() == take) {
                return one;
            }
        }
        if (numbered.isEmpty()) {
            // In record mode a take beyond the last one is recorded. In replay it starts again at the first.
            return take <= older.size() || !recording ? older.get((take - 1) % older.size()) : null;
        }
        return take <= older.size() ? older.get(take - 1) : null;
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
        var forward = forward(exchange, path, text);
        long started = System.nanoTime();
        HttpResponse<String> answer = this.upstream.send(forward, HttpResponse.BodyHandlers.ofString());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        JsonNode body = this.json.readTree(answer.body());
        if (answer.statusCode() >= 500 || NEVER_RECORDED.contains(answer.statusCode())) {
            log.warn("NOT RECORDED {} because the provider answered {}: {}", key, answer.statusCode(), answer.body());
        }
        else {
            String file = save(path, text, request, key, answer.statusCode(), body, elapsedMs, null);
            log.info("RECORDED    {} -> {} (status {}, {} ms)", key, file, answer.statusCode(), elapsedMs);
        }
        count(body);
        respond(exchange, answer.statusCode(), body);
    }

    private String save(String path, String text, JsonNode request, String key, int status, JsonNode body,
            long elapsedMs, List<StreamLine> events)
            throws IOException {
        Path dir = Path.of(this.properties.dir());
        Files.createDirectories(dir);
        List<Recording> takes = this.recordings.computeIfAbsent(key, k -> new ArrayList<>());
        // A recording that says its take replaces the one of the same take. Every other one is added.
        int slot = takes.size();
        for (int i = 0; i < takes.size(); i++) {
            if (takes.get(i).take() == this.take) {
                slot = i;
            }
        }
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
        recording.put("take", this.take);
        if (request != null) {
            recording.set("request", request);
        }
        else {
            recording.put("requestText", text);
        }
        ObjectNode response = recording.putObject("response");
        response.put("status", status);
        response.put("elapsedMs", elapsedMs);
        if (events == null) {
            response.set("body", body);
        }
        else {
            var array = response.putArray("events");
            events.forEach(event -> array.addObject().put("atMs", event.atMs()).put("line", event.line()));
        }
        Files.writeString(dir.resolve(file), this.json.writerWithDefaultPrettyPrinter().writeValueAsString(recording)
                + "\n");
        Recording saved = new Recording(file, request, status, body, elapsedMs, events, this.take);
        if (slot < takes.size()) {
            takes.set(slot, saved);
        }
        else {
            takes.add(saved);
        }
        return file;
    }

    /**
     * Since section 24, requests whose path starts with /local/ are for the model on our own
     * machine: they go to nimbus.replay.local-upstream, without the prefix. Everything else goes to
     * the provider. A request without a key (the local model needs none) is passed on without one.
     */
    private HttpRequest forward(HttpExchange exchange, String path, String text) {
        boolean local = path.startsWith(LOCAL) && this.properties.localUpstream() != null;
        var forward = HttpRequest.newBuilder(URI.create(local
                ? this.properties.localUpstream() + path.substring(LOCAL.length() - 1)
                : this.properties.upstream() + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(text));
        String key = exchange.getRequestHeaders().getFirst("Authorization");
        if (key != null) {
            forward.header("Authorization", key);
        }
        return forward.build();
    }

    /** Passes a streamed answer through to the caller line by line, noting when each line arrived. */
    private void recordStream(HttpExchange exchange, String path, String text, JsonNode request, String key)
            throws IOException, InterruptedException {
        var forward = forward(exchange, path, text);
        long started = System.nanoTime();
        HttpResponse<java.util.stream.Stream<String>> answer = this.upstream.send(forward, HttpResponse.BodyHandlers.ofLines());
        String contentType = answer.headers().firstValue("Content-Type").orElse("");
        if (!contentType.startsWith("text/event-stream")) {
            String body = answer.body().collect(java.util.stream.Collectors.joining("\n"));
            log.warn("NOT RECORDED {} because the provider did not stream ({}): {}", key, answer.statusCode(), body);
            respond(exchange, answer.statusCode(), this.json.readTree(body));
            return;
        }
        var events = new ArrayList<StreamLine>();
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(answer.statusCode(), 0);
        var out = exchange.getResponseBody();
        try (var lines = answer.body()) {
            for (String line : (Iterable<String>) lines::iterator) {
                events.add(new StreamLine((System.nanoTime() - started) / 1_000_000, line));
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        String file = save(path, text, request, key, answer.statusCode(), null, elapsedMs, events);
        log.info("RECORDED    {} -> {} (stream, {} lines, {} ms)", key, file, events.size(), elapsedMs);
    }

    /** Sends the recorded lines back at the pace they arrived, never waiting longer than maxDelayMs in total. */
    private void replayStream(HttpExchange exchange, Recording recording) throws IOException, InterruptedException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(recording.status(), 0);
        var out = exchange.getResponseBody();
        long started = System.nanoTime();
        for (StreamLine event : recording.events()) {
            long wait = Math.min(event.atMs(), this.properties.maxDelayMs()) - (System.nanoTime() - started) / 1_000_000;
            if (wait > 0) {
                Thread.sleep(wait);
            }
            out.write((event.line() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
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

    /**
     * What has passed through this server since the start, counted at the server and not by the framework that
     * made the call. Whole answers are counted. Not counted: a streamed answer, and a request that has no recording.
     *
     * @param modelCalls answers that say how many tokens went in and how many came out; a call to
     *        the embedding model says neither in those words, and is not counted
     */
    public record Tally(int modelCalls, long inputTokens, long outputTokens) {

        public Tally since(Tally earlier) {
            return new Tally(this.modelCalls - earlier.modelCalls, this.inputTokens - earlier.inputTokens,
                    this.outputTokens - earlier.outputTokens);
        }
    }

    /** The three counts in one value, so that a reader never sees one count of a call without the others. */
    private final java.util.concurrent.atomic.AtomicReference<Tally> counted =
            new java.util.concurrent.atomic.AtomicReference<>(new Tally(0, 0, 0));

    /**
     * Read it before and after a piece of work to know what that work used. It counts the whole answers
     * of everybody who uses this server, so it is right only for work that runs alone.
     */
    public Tally tally() {
        return this.counted.get();
    }

    private void count(JsonNode body) {
        JsonNode usage = body == null ? null : body.get("usage");
        if (usage != null && usage.has("input_tokens") && usage.has("output_tokens")) {
            long in = usage.get("input_tokens").asLong();
            long out = usage.get("output_tokens").asLong();
            this.counted.updateAndGet(now -> new Tally(now.modelCalls() + 1, now.inputTokens() + in, now.outputTokens() + out));
        }
    }
}
