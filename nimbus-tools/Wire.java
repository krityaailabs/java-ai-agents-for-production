import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * One MCP request, sent by hand, with everything that crosses the wire printed. No library:
 * the JDK's HTTP client and strings. Run it from the repository folder.
 *
 *   java nimbus-tools/Wire.java tools/list
 *   java nimbus-tools/Wire.java tools/call recentBills customerId=1042 count=1
 *   java nimbus-tools/Wire.java forget        forgets the session it keeps in .mcp-session
 *   java nimbus-tools/Wire.java claims        prints what the token in MCP_TOKEN says, and sends nothing
 *
 * Environment variables: MCP_URL is the server (default http://localhost:8085/mcp), and
 * MCP_VERSION is the revision of the protocol to speak (default 2026-07-28). With MCP_COMMAND
 * set, no URL is used: the command is started as a child process and spoken to over its
 * standard input and output. MCP_CUSTOMER is the customer a request is for, and MCP_TOKEN is the
 * token that says which host is calling: MCP_TOKEN=$(nimbus-tools/token.sh selfservice-app bills:read)
 */
public class Wire {

    static final String URL = System.getenv().getOrDefault("MCP_URL", "http://localhost:8085/mcp");

    static final String VERSION = System.getenv().getOrDefault("MCP_VERSION", "2026-07-28");

    /** Revisions before 2026-07-28 open with a handshake and then carry a session id. */
    static final boolean HANDSHAKE = VERSION.compareTo("2026-07-28") < 0;

    /** For the stdio transport: the command that starts the server. */
    static final String COMMAND = System.getenv("MCP_COMMAND");

    /** Whose data a request is for. A host knows it from its own request; here it is typed. */
    static final String CUSTOMER = System.getenv("MCP_CUSTOMER");

    /** The token that says which host is calling, if the server asks for one. See token.sh. */
    static final String TOKEN = System.getenv("MCP_TOKEN");

    static final Path SESSION = Path.of(".mcp-session");

    static final String WHO = "{\"name\":\"wire\",\"version\":\"0.1.0\"}";

    static final HttpClient HTTP = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: java nimbus-tools/Wire.java <method> [<name> [key=value ...]]");
            return;
        }
        if (args[0].equals("forget")) {
            System.out.println(Files.deleteIfExists(SESSION) ? "Session forgotten." : "There was no session.");
            return;
        }
        if (args[0].equals("claims")) {
            // A token is three parts with dots between them. The middle part is JSON, in Base64: anybody can read it.
            String[] parts = TOKEN == null ? new String[0] : TOKEN.split("\\.");
            System.out.println(parts.length != 3 ? "MCP_TOKEN holds no token."
                    : pretty(new String(java.util.Base64.getUrlDecoder().decode(parts[1]))));
            return;
        }
        String method = args[0];
        String name = args.length > 1 ? args[1] : null;
        String session = null;
        if (HANDSHAKE && COMMAND == null) {
            session = Files.exists(SESSION) ? Files.readString(SESSION).trim() : handshake();
        }
        List<String> params = new ArrayList<>();
        if (name != null) {
            params.add("\"name\":\"" + name + "\"");
            params.add("\"arguments\":{" + arguments(args) + "}");
        }
        if (!HANDSHAKE) {
            // No handshake: every request says which revision it speaks and what the client can do.
            params.add("\"_meta\":{" + (CUSTOMER == null ? "" : "\"mobile.nimbus/customerId\":" + CUSTOMER + ",")
                    + "\"io.modelcontextprotocol/protocolVersion\":\"" + VERSION + "\","
                    + "\"io.modelcontextprotocol/clientCapabilities\":{},"
                    + "\"io.modelcontextprotocol/clientInfo\":" + WHO + "}");
        }
        String body = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"" + method + "\""
                + (params.isEmpty() ? "" : ",\"params\":{" + String.join(",", params) + "}") + "}";
        if (COMMAND != null) {
            overStdio(body);
            return;
        }
        send(method, name, session, body, true);
    }

    /** The stdio transport: start the server, write one line to it, read one line back, stop it. */
    static void overStdio(String body) throws Exception {
        Process server = new ProcessBuilder(COMMAND.split(" ")).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var toServer = server.outputWriter(); var fromServer = server.inputReader()) {
            System.out.println("> (started: " + COMMAND + ")");
            System.out.println("> " + body);
            toServer.write(body + "\n");
            toServer.flush();
            String line = fromServer.readLine();
            while (line != null && line.isBlank()) {
                line = fromServer.readLine();
            }
            if (line != null && line.startsWith("{")) {
                System.out.println("< " + pretty(line));
            }
            else {
                System.out.println("< NOT A JSON-RPC MESSAGE. The first line on the server's standard output was:");
                System.out.println("< [" + line + "]");
            }
        }
        finally {
            // A stdio server lives as long as its host wants it.
            server.destroy();
        }
    }

    /** The two messages that open a session. Returns the id the server gave it, or null if it gave none. */
    static String handshake() throws Exception {
        HttpResponse<String> hello = send("initialize", null, null,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"" + VERSION
                        + "\",\"capabilities\":{},\"clientInfo\":" + WHO + "}}",
                false);
        String session = hello.headers().firstValue("Mcp-Session-Id").orElse(null);
        if (hello.statusCode() != 200) {
            System.out.println("The handshake failed with HTTP " + hello.statusCode() + ":");
            System.out.println(pretty(json(hello)));
            System.exit(1);
        }
        send("notifications/initialized", null, session,
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", false);
        if (session == null) {
            System.out.println("(handshake done; this server gave no session id)");
            return null;
        }
        Files.writeString(SESSION, session);
        System.out.println("(handshake done, session " + session + " kept in " + SESSION + ")");
        return session;
    }

    static HttpResponse<String> send(String method, String name, String session, String body, boolean print)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(URL))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        List<String> shown = new ArrayList<>();
        if (!method.equals("initialize")) {
            request.header("MCP-Protocol-Version", VERSION);
            shown.add("MCP-Protocol-Version: " + VERSION);
        }
        if (session != null) {
            request.header("Mcp-Session-Id", session);
            shown.add("Mcp-Session-Id: " + session);
        }
        if (TOKEN != null && !TOKEN.isBlank()) {
            request.header("Authorization", "Bearer " + TOKEN);
            // A token is a password for as long as it lives. It is sent, and it is not printed.
            shown.add("Authorization: Bearer (a token of " + TOKEN.length() + " characters)");
        }
        if (!HANDSHAKE) {
            // The method and the tool's name again, as headers, for whatever sits in front of the server.
            request.header("Mcp-Method", method);
            shown.add("Mcp-Method: " + method);
            if (name != null) {
                request.header("Mcp-Name", name);
                shown.add("Mcp-Name: " + name);
            }
        }
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (print) {
            System.out.println("> POST " + URI.create(URL).getPath());
            shown.forEach(header -> System.out.println("> " + header));
            System.out.println("> " + body);
            System.out.println("< HTTP " + response.statusCode() + "  "
                    + response.headers().firstValue("Content-Type").orElse("no body"));
            // What a server says to a caller that it turns away: where to get a token, or what the token lacks.
            response.headers().firstValue("WWW-Authenticate")
                .ifPresent(challenge -> System.out.println("< WWW-Authenticate: " + challenge));
            String answer = pretty(json(response));
            // An answer is printed whole, unless it is somebody's stack trace.
            System.out.println(!answer.contains("\"stackTrace\"") ? answer
                    : answer.substring(0, 700) + "\n... and " + (answer.length() - 700) + " more characters");
        }
        return response;
    }

    /** The JSON of an answer. A server may send it as it is, or as an event of an event stream. This assumes one event. */
    static String json(HttpResponse<String> response) {
        if (!response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream")) {
            return response.body();
        }
        return response.body().lines().filter(line -> line.startsWith("data:")).map(line -> line.substring(5).trim())
            .reduce("", (all, line) -> all + line);
    }

    /** key=value pairs as the members of a JSON object. A value that is a whole number is sent as a number. */
    static String arguments(String[] args) {
        List<String> members = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            String key = args[i].substring(0, args[i].indexOf('='));
            String value = args[i].substring(args[i].indexOf('=') + 1);
            members.add("\"" + key + "\":" + (value.matches("-?\\d+") ? value : "\"" + value + "\""));
        }
        return String.join(",", members);
    }

    /** Indents JSON so that a person can read it. It changes white space only. */
    static String pretty(String json) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\') {
                    out.append(json.charAt(++i));
                }
                else if (c == '"') {
                    inString = false;
                }
            }
            else if (c == '"') {
                inString = true;
                out.append(c);
            }
            else if ((c == '{' || c == '[') && i + 1 < json.length() && json.charAt(i + 1) == (c == '{' ? '}' : ']')) {
                out.append(c).append(json.charAt(++i));
            }
            else if (c == '{' || c == '[') {
                out.append(c).append('\n').append("  ".repeat(++depth));
            }
            else if (c == '}' || c == ']') {
                out.append('\n').append("  ".repeat(--depth)).append(c);
            }
            else if (c == ',') {
                out.append(c).append('\n').append("  ".repeat(depth));
            }
            else if (c == ':') {
                out.append(": ");
            }
            else if (!Character.isWhitespace(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

}
