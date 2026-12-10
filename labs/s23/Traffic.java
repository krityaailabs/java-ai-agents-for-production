import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A week of the advisers' questions, sent to the assistant the way a screen sends them, plus the
 * same few questions from the app and about our rules every week. Section 23.
 *
 *   java labs/s23/Traffic.java apart           the old screen: every question a conversation of its own
 *   java labs/s23/Traffic.java calls           the new screen: every call one conversation
 *   java labs/s23/Traffic.java calls --each    and a line for every question
 *
 * It reads docs/traffic/adviser-calls.json with a few regular expressions, to need nothing but
 * the JDK. It prints what a screen could know: how many requests it sent, and the tokens that the
 * assistant reported in its answers.
 */
public class Traffic {

    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    static final String BASE = System.getProperty("base", "http://localhost:8080");

    /** The app's questions and the questions about our rules: the same every week. */
    static final String[][] EVERY_WEEK = {
        { "/selfservice", "{\"customerId\": 1042, \"question\": \"Is my newest bill paid?\"}" },
        { "/selfservice", "{\"customerId\": 1042, \"question\": \"Did my bill go up compared with last month?\"}" },
        { "/selfservice", "{\"customerId\": 1042, \"question\": \"What do my last three bills add up to?\"}" },
        { "/policy/ask", "{\"question\": \"How much does it cost to pause my plan?\"}" },
    };

    public static void main(String[] args) throws Exception {
        boolean calls = args.length > 0 && args[0].equals("calls");
        boolean each = java.util.Arrays.asList(args).contains("--each");
        String file = Files.readString(Path.of("docs/traffic/adviser-calls.json"));
        long tokens = 0;
        int requests = 0;
        // One block for each call: from its name to the next call. The facts of a question are lists of their own.
        String[] blocks = file.split("\"call\": \"");
        for (int b = 1; b < blocks.length; b++) {
            String block = blocks[b];
            String name = block.substring(0, block.indexOf('"'));
            Matcher customer = Pattern.compile("\"customerId\": (\\d+)").matcher(block);
            if (!customer.find()) {
                throw new IllegalStateException("call " + name + " has no customerId");
            }
            String conversation = null;
            int turn = 0;
            Matcher question = Pattern.compile("\"question\": \"([^\"]*)\"").matcher(block);
            while (question.find()) {
                String body = "{\"customerId\": " + customer.group(1) + ", \"question\": \"" + question.group(1) + "\""
                        + (calls && conversation != null ? ", \"conversation\": \"" + conversation + "\"" : "") + "}";
                String answer = post("/assist", body);
                conversation = calls ? field(answer, "conversation") : null;
                turn = calls ? turn + 1 : 1;
                int in = Integer.parseInt(field(answer, "promptTokens"));
                tokens += in;
                requests++;
                if (each) {
                    System.out.printf("call %s  turn %d  tokens in %5d%n", name, turn, in);
                }
            }
        }
        for (String[] request : EVERY_WEEK) {
            post(request[0], request[1]);
        }
        System.out.printf("%s: %d requests to /assist, %d tokens in. And %d other requests, the same every week.%n",
                calls ? "calls" : "apart", requests, tokens, EVERY_WEEK.length);
    }

    static String post(String path, String body) throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(BASE + path))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException(path + " answered HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"?([^\",\\s}]*)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("no " + name + " in " + json);
        }
        return m.group(1);
    }
}
