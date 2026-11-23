package mobile.nimbus.assistant.byhand;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** The model call again, with records on both sides and a JSON library in between. */
@Component
public class JdkModelClient {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** Field names in snake_case, as the provider writes them. A null field is left out of the request. */
    static final JsonMapper JSON = JsonMapper.builder()
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .changeDefaultPropertyInclusion(include -> include.withValueInclusion(JsonInclude.Include.NON_NULL))
        .build();

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    public JdkModelClient(@Value("${spring.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${spring.ai.openai.responses.model}") String model) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
    }

    /** A request for the configured model, ready to be adjusted. */
    public ModelRequest request(String instructions, String input) {
        return ModelRequest.of(this.model, instructions, input);
    }

    public ModelResponse send(ModelRequest request) throws IOException, InterruptedException {
        HttpRequest http = HttpRequest.newBuilder(URI.create(this.baseUrl + "/responses"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + this.apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request)))
            .build();
        HttpResponse<String> response = this.http.send(http, HttpResponse.BodyHandlers.ofString());
        return JSON.readValue(response.body(), ModelResponse.class);
    }
}
