package mobile.nimbus.assistant.byhand;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.meter.MeteredModel;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** The model call again, with records on both sides and a JSON library in between. */
@Component
public class JdkModelClient implements ModelClient {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** Field names in snake_case, as the provider writes them. A null field is left out of the request. */
    static final JsonMapper JSON = JsonMapper.builder()
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .changeDefaultPropertyInclusion(include -> include.withValueInclusion(JsonInclude.Include.NON_NULL))
        .build();

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    private final ObservationRegistry observations;

    public JdkModelClient(@Value("${spring.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${spring.ai.openai.responses.model}") String model, ObservationRegistry observations) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.observations = observations;
    }

    /** A request for the configured model, ready to be adjusted. */
    public ModelRequest request(String instructions, String input) {
        return ModelRequest.of(this.model, instructions, input);
    }

    public ModelResponse send(ModelRequest request) throws IOException, InterruptedException {
        return JSON.readValue(post(request).body(), ModelResponse.class);
    }

    @Override
    public Reply ask(String instructions, String input) {
        return ask(request(instructions, input));
    }

    public Reply ask(ModelRequest request) {
        try {
            HttpResponse<String> response = post(request);
            try {
                return toReply(response.statusCode(), JSON.readValue(response.body(), ModelResponse.class));
            }
            catch (RuntimeException ex) {
                // Something answered, but not in the shape we expect: a gateway's HTML page, for example.
                return new Reply.Failed(response.statusCode(), "unreadable answer: " + ex.getClass().getSimpleName());
            }
        }
        catch (IOException ex) {
            return new Reply.Failed(0, ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Reply.Failed(0, "interrupted while waiting for the model");
        }
    }

    static Reply toReply(int status, ModelResponse body) {
        if (body.error() != null) {
            return new Reply.Failed(status, body.error().message());
        }
        if ("incomplete".equals(body.status())) {
            return new Reply.CutOff(body.incompleteDetails().reason(), body.usage().outputTokens());
        }
        if (body.refusal().isPresent()) {
            return new Reply.Refused(body.refusal().get());
        }
        return new Reply.Answer(body.text(), body.usage().inputTokens(), body.usage().outputTokens());
    }

    private HttpResponse<String> post(ModelRequest request) throws IOException, InterruptedException {
        HttpRequest http = HttpRequest.newBuilder(URI.create(this.baseUrl + "/responses"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + this.apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request)))
            .build();
        // Section 23: this call is timed and priced like every other call to the model.
        return MeteredModel.byHand(this.observations, this.model, () -> this.http.send(http, HttpResponse.BodyHandlers.ofString()));
    }
}
