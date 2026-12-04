package mobile.nimbus.outage;

import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Asks the outage agent, in the assistant, what an incident is: once for each incident, never for each event. */
@Component
class Assessor {

    private static final Logger log = LoggerFactory.getLogger(Assessor.class);

    /** What the assistant answers. Only the fields this worker uses. */
    record Assessment(String kind, List<String> towers, List<String> areas, Integer etaMinutes, String plannedUntil,
            List<String> doubts, String stop, int modelCalls) {
    }

    record Incident(String tower, int lines, Instant from, Instant to) {
    }

    private final RestClient assistant;

    /**
     * Asked again: a connection that was refused, a sure "not started" in the words of lecture 17.4.
     * Not a timeout: the run may be going on in the assistant, and a second one would be paid for too.
     */
    private final Retry notStarted;

    Assessor(@Value("${nimbus.outage.assistant-url}") String url, @Value("${nimbus.outage.assess-timeout:40s}") Duration timeout,
            @Value("${nimbus.outage.assess-retry.max-attempts:3}") int maxAttempts,
            @Value("${nimbus.outage.assess-retry.first-wait:1s}") Duration firstWait) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(timeout);
        this.assistant = RestClient.builder().baseUrl(url).requestFactory(requests).build();
        this.notStarted = Retry.of("assess", RetryConfig.custom()
            .maxAttempts(maxAttempts)
            .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(firstWait, 2.0, 0.5))
            .retryOnException(failed -> failed instanceof ResourceAccessException && failed.getCause() instanceof ConnectException)
            .build());
    }

    /** @return the agent's assessment, or null when there is none: the caller then tells the customers what it knows */
    Assessment assess(Incident incident) {
        try {
            return this.notStarted.executeSupplier(
                    () -> this.assistant.post().uri("/internal/outage/assess").body(incident).retrieve().body(Assessment.class));
        }
        catch (RestClientException failed) {
            log.warn("OUTAGE no assessment for {}: {}", incident.tower(), failed.toString());
            return null;
        }
    }
}
