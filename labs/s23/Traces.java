import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The traces that Jaeger keeps for the assistant, one line for each task, oldest first: what the
 * task cost, and the input tokens of each of its model calls. Section 23.
 *
 *   java labs/s23/Traces.java assist          the tasks of the advisers' assistant
 *   java labs/s23/Traces.java selfservice     the tasks of the self-service channel, with every span
 *   java labs/s23/Traces.java count 0.0002    how many traces Jaeger kept, and how many tasks cost more than $0.0002
 *
 * It reads Jaeger's HTTP API (version 3) on localhost:16686 with a few regular expressions, to need
 * nothing but the JDK.
 */
public class Traces {

    record Span(String trace, String id, String parent, String name, long startNanos, Map<String, String> tags) {
    }

    public static void main(String[] args) throws Exception {
        String what = args.length > 0 ? args[0] : "assist";
        Map<String, List<Span>> traces = read(what.equals("count") ? null : "task " + what);
        if (what.equals("count")) {
            double threshold = Double.parseDouble(args.length > 1 ? args[1] : "0.0002");
            long tasks = 0, above = 0;
            for (List<Span> trace : traces.values()) {
                Span task = task(trace);
                if (task != null) {
                    tasks++;
                    if (Double.parseDouble(task.tags().getOrDefault("nimbus.cost.usd", "0")) > threshold) {
                        above++;
                    }
                }
            }
            System.out.printf("traces kept: %d. Tasks among them: %d. Tasks above $%s: %d%n", traces.size(), tasks,
                    args.length > 1 ? args[1] : "0.0002", above);
            return;
        }
        List<List<Span>> ordered = new ArrayList<>(traces.values());
        ordered.sort(Comparator.comparingLong(trace -> trace.stream().mapToLong(Span::startNanos).min().orElse(0)));
        int n = 0;
        for (List<Span> trace : ordered) {
            Span task = task(trace);
            if (task == null) {
                continue;
            }
            n++;
            var calls = new ArrayList<String>();
            trace.stream().filter(span -> span.name().startsWith("chat ")).sorted(Comparator.comparingLong(Span::startNanos))
                .forEach(span -> calls.add(span.tags().get("gen_ai.usage.input_tokens")));
            System.out.printf("%2d  %-17s $%-12s input tokens of each model call: %s%n", n, task.name(),
                    task.tags().get("nimbus.cost.usd"), String.join(", ", calls));
            if (what.equals("selfservice")) {
                long start = trace.stream().mapToLong(Span::startNanos).min().orElse(0);
                for (Span span : trace.stream().sorted(Comparator.comparingLong(Span::startNanos)).toList()) {
                    System.out.printf("      +%5d ms  %s%n", (span.startNanos() - start) / 1_000_000, span.name());
                }
            }
        }
    }

    static Span task(List<Span> trace) {
        return trace.stream().filter(span -> span.name().startsWith("task ")).findFirst().orElse(null);
    }

    static Map<String, List<Span>> read(String operation) throws Exception {
        Instant now = Instant.now();
        String url = "http://localhost:16686/api/v3/traces?query.service_name=nimbus-assistant&query.search_depth=1000"
                + "&query.start_time_min=" + now.minus(6, ChronoUnit.HOURS) + "&query.start_time_max=" + now.plus(1, ChronoUnit.MINUTES)
                + (operation == null ? "" : "&query.operation_name=" + URLEncoder.encode(operation, StandardCharsets.UTF_8).replace("+", "%20"));
        HttpResponse<String> response = HttpClient.newHttpClient()
            .send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString());
        Map<String, List<Span>> traces = new LinkedHashMap<>();
        if (response.statusCode() == 404) {
            return traces; // Jaeger's answer when no trace matches
        }
        // Every span starts with its trace id, and holds no object that does.
        for (String one : response.body().split("\\{\"traceId\":\"")) {
            Matcher head = Pattern.compile("^([0-9a-f]+)\",\"spanId\":\"([0-9a-f]+)\"(?:,\"parentSpanId\":\"([0-9a-f]*)\")?.*?\"name\":\"([^\"]*)\".*?\"startTimeUnixNano\":\"(\\d+)\"")
                .matcher(one);
            if (!head.find()) {
                continue;
            }
            var tags = new LinkedHashMap<String, String>();
            Matcher tag = Pattern.compile("\\{\"key\":\"([^\"]+)\",\"value\":\\{\"[a-zA-Z]+Value\":\"?([^\"}]*)\"?\\}\\}").matcher(one);
            while (tag.find()) {
                tags.put(tag.group(1), tag.group(2));
            }
            traces.computeIfAbsent(head.group(1), id -> new ArrayList<>())
                .add(new Span(head.group(1), head.group(2), head.group(3), head.group(4), Long.parseLong(head.group(5)), tags));
        }
        return traces;
    }
}
