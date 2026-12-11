package mobile.nimbus.assistant.access;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The token of one host. A host asks the tools server without knowing whether it wants a token.
 * When the answer is 401, this class reads where the server says tokens come from, checks that
 * this is the authorization server we trust, and asks it for a token in the host's own name:
 * no person logs in. A token is kept until its server refuses it, and is shown to no other server.
 */
public class AccessTokens {

    private static final Logger log = LoggerFactory.getLogger(AccessTokens.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Pattern PARAMETER = Pattern.compile("(\\w+)=\"([^\"]*)\"");

    /** The host was sent somewhere it will not go, or was refused where it went. Its secret was not sent. */
    public static class AccessRefused extends IllegalStateException {

        public AccessRefused(String message) {
            super(message);
        }

    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final String clientId;

    private final String clientSecret;

    private final String scope;

    private final String trustedIssuer;

    /** For each server, by the address we call, the token that was issued for it. */
    private final Map<String, String> tokens = new ConcurrentHashMap<>();

    /** Held while this host asks for a token, so that it asks once however many requests were refused. */
    private final ReentrantLock asking = new ReentrantLock();

    public AccessTokens(String clientId, String clientSecret, String scope, String trustedIssuer) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.scope = scope;
        this.trustedIssuer = trustedIssuer;
    }

    /** The token this host holds for this server, or null when the server has not asked for one yet. */
    public String heldFor(URI server) {
        return this.tokens.get(server.toString());
    }

    /**
     * A server answered 401 or 403.
     *
     * @param asked the address the host called
     * @param challenge the server's WWW-Authenticate header, or null
     * @return true when the host now holds a new token and should ask once more
     */
    public boolean after(URI asked, int status, String challenge) {
        return after(asked, status, challenge, null);
    }

    /**
     * @param shown the token that the refused request carried, or null. Two requests can be refused
     *        at the same moment for the same old token. The second one to get here finds a newer
     *        token already held, and asks for none.
     */
    public boolean after(URI asked, int status, String challenge, String shown) {
        // A lock and not "synchronized": this method waits for three answers from the network, and on
        // Java 21 a virtual thread that waits inside "synchronized" keeps its carrier thread to itself.
        try {
            // A thread that is told to stop while it waits here stops waiting: its run has no time left.
            this.asking.lockInterruptibly();
        }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
        try {
            // Another request was refused at the same moment and has fetched a token already: use that one.
            if (status == 401 && this.tokens.containsKey(asked.toString())) {
                return true;
            }
            return askAfter(asked, status, challenge);
        }
        finally {
            this.asking.unlock();
        }
    }

    private boolean askAfter(URI asked, int status, String challenge) {
        if (status == 403) {
            // Asking again would get the same answer: this host was not given that scope.
            log.warn("ACCESS {} is not allowed at {}: {}", this.clientId, asked, challenge);
            return false;
        }
        String metadataUrl = parameter(challenge, "resource_metadata");
        if (metadataUrl == null) {
            throw new AccessRefused("The server at " + asked + " answered 401 and did not say where its tokens come from");
        }
        if (!sameOrigin(URI.create(metadataUrl), asked)) {
            throw new AccessRefused("The server at " + asked + " points to a document at another address: " + metadataUrl);
        }
        JsonNode server = get(metadataUrl);
        String resource = server.path("resource").asString("");
        if (!resource.equals(asked.toString())) {
            throw new AccessRefused("The document at " + metadataUrl + " describes " + resource + ", and we called " + asked);
        }
        boolean named = false;
        for (JsonNode issuer : server.path("authorization_servers")) {
            named |= issuer.asString("").equals(this.trustedIssuer);
        }
        if (!named) {
            // Whoever answers 401 chooses where we go next. Our secret goes to one address only.
            throw new AccessRefused("The server at " + asked + " asks for tokens of " + server.path("authorization_servers")
                    + ". This host only asks " + this.trustedIssuer);
        }
        JsonNode issuer = get(this.trustedIssuer + "/.well-known/oauth-authorization-server");
        String endpoint = issuer.path("token_endpoint").asString("");
        if (!issuer.path("issuer").asString("").equals(this.trustedIssuer)
                || !sameOrigin(URI.create(endpoint), URI.create(this.trustedIssuer))) {
            throw new AccessRefused("The authorization server at " + this.trustedIssuer + " describes itself as somebody else");
        }
        String asScope = parameter(challenge, "scope") != null ? parameter(challenge, "scope") : this.scope;
        this.tokens.put(resource, ask(endpoint, resource, asScope));
        log.info("ACCESS {} has a new token for {}", this.clientId, resource);
        return true;
    }

    private String ask(String endpoint, String resource, String asScope) {
        String form = "grant_type=client_credentials&scope=" + encoded(asScope) + "&resource=" + encoded(resource);
        String basic = Base64.getEncoder()
            .encodeToString((this.clientId + ":" + this.clientSecret).getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
            .timeout(Duration.ofSeconds(3))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Authorization", "Basic " + basic)
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();
        HttpResponse<String> response = send(request);
        JsonNode answer = JSON.readTree(response.body().isBlank() ? "{}" : response.body());
        if (response.statusCode() != 200 || !answer.hasNonNull("access_token")) {
            throw new AccessRefused("The authorization server gave " + this.clientId + " no token for " + resource
                    + ": HTTP " + response.statusCode() + " " + answer.path("error").asString(""));
        }
        return answer.get("access_token").asString();
    }

    private JsonNode get(String url) {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).build());
        if (response.statusCode() != 200) {
            throw new AccessRefused("No document at " + url + ": HTTP " + response.statusCode());
        }
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return this.http.send(request, HttpResponse.BodyHandlers.ofString());
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AccessRefused("Interrupted while asking " + request.uri());
        }
        catch (java.io.IOException unreachable) {
            throw new AccessRefused(request.uri() + " did not answer: " + unreachable);
        }
    }

    static String parameter(String challenge, String name) {
        Matcher parameters = PARAMETER.matcher(challenge == null ? "" : challenge);
        while (parameters.find()) {
            if (parameters.group(1).equals(name)) {
                return parameters.group(2);
            }
        }
        return null;
    }

    private static boolean sameOrigin(URI one, URI other) {
        return one.getScheme() != null && one.getScheme().equals(other.getScheme()) && one.getHost() != null
                && one.getHost().equals(other.getHost()) && one.getPort() == other.getPort();
    }

    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

}
