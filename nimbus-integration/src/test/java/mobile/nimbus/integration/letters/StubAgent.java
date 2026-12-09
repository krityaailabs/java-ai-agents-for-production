package mobile.nimbus.integration.letters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A stand-in for the assistant's letter service, on a free port. Each path answers with the body
 * that a test put there, after the delay the test chose for it, and every request is kept.
 */
public final class StubAgent implements AutoCloseable {

    record Call(String path, String body) {
    }

    final List<Call> calls = new CopyOnWriteArrayList<>();

    public final Map<String, String> answers = new ConcurrentHashMap<>();

    final Map<String, Integer> statuses = new ConcurrentHashMap<>();

    /** How long each path takes to answer, in milliseconds. */
    final Map<String, Long> delays = new ConcurrentHashMap<>();

    /** A path with a gate answers only when the test opens the gate. */
    final Map<String, CountDownLatch> gates = new ConcurrentHashMap<>();

    /** For each path, the numbers of the requests (1, 2, ...) that are answered 500. */
    public final Map<String, Set<Integer>> failOn = new ConcurrentHashMap<>();

    /** For each path, how many of the next requests are answered with the status in {@link #busyStatus}. */
    final Map<String, AtomicInteger> busyFor = new ConcurrentHashMap<>();

    final Map<String, Integer> busyStatus = new ConcurrentHashMap<>();

    /** For each path, the most requests the stand-in has had open on it at the same time. */
    final Map<String, AtomicInteger> mostAtOnce = new ConcurrentHashMap<>();

    private final Map<String, AtomicInteger> open = new ConcurrentHashMap<>();

    private final HttpServer server;

    private StubAgent() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.start();
    }

    public static StubAgent start() {
        try {
            return new StubAgent();
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public String address() {
        return "localhost:" + this.server.getAddress().getPort();
    }

    public long count(String path) {
        return this.calls.stream().filter(c -> c.path().equals(path)).count();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        this.calls.add(new Call(path, body));
        int number = (int) count(path);
        int now = this.open.computeIfAbsent(path, p -> new AtomicInteger()).incrementAndGet();
        this.mostAtOnce.computeIfAbsent(path, p -> new AtomicInteger()).accumulateAndGet(now, Math::max);
        try {
            Thread.sleep(this.delays.getOrDefault(path, 0L));
            CountDownLatch gate = this.gates.get(path);
            if (gate != null) {
                gate.await();
            }
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        String answer = this.answers.getOrDefault(path, "{}");
        for (var entry : this.answers.entrySet()) {
            // An answer can be chosen by a piece of the request, written as path|piece.
            String[] key = entry.getKey().split("\\|", 2);
            if (key.length == 2 && key[0].equals(path) && body.contains(key[1])) {
                answer = entry.getValue();
            }
        }
        // $letterId in an answer stands for the letter the request named.
        Matcher named = Pattern.compile("\"letterId\":\"([^\"]+)\"").matcher(body);
        if (named.find()) {
            answer = answer.replace("$letterId", named.group(1));
        }
        byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            int status = this.statuses.getOrDefault(path, 200);
            if (this.failOn.getOrDefault(path, Set.of()).contains(number)) {
                status = 500;
            }
            AtomicInteger busy = this.busyFor.get(path);
            if (busy != null && busy.getAndDecrement() > 0) {
                status = this.busyStatus.getOrDefault(path, 503);
            }
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
        finally {
            this.open.get(path).decrementAndGet();
            exchange.close();
        }
    }

    @Override
    public void close() {
        this.server.stop(0);
    }
}
