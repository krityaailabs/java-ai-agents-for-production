package mobile.nimbus.assistant.byhand;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.meter.MeteredModel;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** One call to the model with nothing but the JDK: no framework, no JSON library. */
@Component
public class RawModelCall {

    static final String ONE_LINE = "You write payment reminders for Nimbus Mobile. "
            + "Reply with one polite sentence that states the amount and the due date.";

    static final String TWO_LINES = """
            You write payment reminders for Nimbus Mobile.
            Reply with one polite sentence that states the amount and the due date.""";

    static final String BILL = "Bill 90313: 470.82 INR was due on 2026-11-05 and is unpaid.";

    private static final String BODY = """
            {
              "model": "%s",
              "instructions": "%s",
              "input": "%s",
              "reasoning": { "effort": "low" },
              "store": false
            }
            """;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    private final ObservationRegistry observations;

    public RawModelCall(@Value("${spring.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${spring.ai.openai.responses.model}") String model, ObservationRegistry observations) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.observations = observations;
    }

    public HttpResponse<String> send(String instructions, String input) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(this.baseUrl + "/responses"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + this.apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(BODY.formatted(this.model, instructions, input)))
            .build();
        // Section 23: this call is timed and priced like every other call to the model.
        return MeteredModel.byHand(this.observations, this.model, () -> this.http.send(request, HttpResponse.BodyHandlers.ofString()));
    }
}
