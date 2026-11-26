package mobile.nimbus.gateway;

import java.io.IOException;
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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The gateway's own tokens for the servers behind it, one for each server. The token a host
 * showed to the gateway was issued for the gateway. It is never sent on: a server behind would
 * refuse it, and it must.
 */
@Component
public class OwnTokens {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final String issuer;

    private final String basic;

    private final String scope;

    private final Map<String, String> tokens = new ConcurrentHashMap<>();

    public OwnTokens(@Value("${nimbus.gateway.authorization-server}") String issuer,
            @Value("${nimbus.gateway.client-id}") String clientId,
            @Value("${nimbus.gateway.client-secret}") String clientSecret,
            @Value("${nimbus.gateway.scope}") String scope) {
        this.issuer = issuer;
        this.basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        this.scope = scope;
    }

    /** The token the gateway holds for this server, or null when the server has not asked for one yet. */
    String heldFor(String server) {
        return this.tokens.get(server);
    }

    /** A server answered 401: the gateway asks the authorization server it is configured with, in its own name. */
    String newFor(String server) throws IOException, InterruptedException {
        JsonNode metadata = JSON.readTree(this.http
            .send(HttpRequest.newBuilder(URI.create(this.issuer + "/.well-known/oauth-authorization-server"))
                .timeout(Duration.ofSeconds(3))
                .build(), HttpResponse.BodyHandlers.ofString())
            .body());
        String form = "grant_type=client_credentials&scope=" + URLEncoder.encode(this.scope, StandardCharsets.UTF_8)
                + "&resource=" + URLEncoder.encode(server, StandardCharsets.UTF_8);
        HttpResponse<String> response = this.http.send(HttpRequest
            .newBuilder(URI.create(metadata.path("token_endpoint").asString()))
            .timeout(Duration.ofSeconds(3))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Authorization", "Basic " + this.basic)
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build(), HttpResponse.BodyHandlers.ofString());
        JsonNode answer = JSON.readTree(response.body().isBlank() ? "{}" : response.body());
        if (response.statusCode() != 200 || !answer.hasNonNull("access_token")) {
            throw new IOException("The authorization server gave the gateway no token for " + server + ": HTTP "
                    + response.statusCode() + " " + answer.path("error").asString(""));
        }
        this.tokens.put(server, answer.get("access_token").asString());
        return this.tokens.get(server);
    }

}
