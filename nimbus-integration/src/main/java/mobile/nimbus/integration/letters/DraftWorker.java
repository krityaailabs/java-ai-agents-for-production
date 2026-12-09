package mobile.nimbus.integration.letters;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.integration.amqp.dsl.Amqp;
import org.springframework.integration.dsl.IntegrationFlow;
import org.springframework.integration.file.dsl.Files;
import org.springframework.integration.handler.advice.RequestHandlerRetryAdvice;
import org.springframework.integration.file.support.FileExistsMode;
import org.springframework.messaging.MessagingException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The agent's worker, in Spring Integration: it takes letters off the queue, asks the agent's
 * service for a draft, and writes the draft beside the letter. One instance of the service runs as
 * many drafts at once as it has consumers, and no more: each consumer handles one message at a time.
 */
@Configuration
@Profile("!window")
@ConditionalOnProperty(name = "nimbus.letters.drafts", havingValue = "queue")
public class DraftWorker {

    private static final Logger log = LoggerFactory.getLogger(DraftWorker.class);

    @Bean
    IntegrationFlow draftFlow(ConnectionFactory rabbit, JsonMapper json,
            @Value("${nimbus.letters.assistant}") String assistant, @Value("${nimbus.letters.out}") String out,
            @Value("${nimbus.letters.workers}") int workers, @Value("${nimbus.letters.worker-timeout}") Duration timeout,
            @Value("${nimbus.letters.worker-retries}") int retries) {
        var http = new SimpleClientHttpRequestFactory();
        http.setConnectTimeout(Duration.ofSeconds(5));
        http.setReadTimeout(timeout);
        RestClient agent = RestClient.builder().baseUrl("http://" + assistant).requestFactory(http).build();
        return IntegrationFlow
            .from(Amqp.inboundAdapter(rabbit, DraftQueue.QUEUE)
                .configureContainer(container -> container.concurrentConsumers(workers).prefetchCount(1)
                    // A draft that failed is not put back on the queue to fail again: it goes to the dead letters.
                    .defaultRequeueRejected(false))
                .errorChannel("draftFailed"))
            .transform(Object.class, body -> body instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : body.toString())
            .enrichHeaders(headers -> headers
                .headerFunction("letterId", message -> json.readTree((String) message.getPayload()).get("letterId").asString()))
            .log(message -> "WORKER " + message.getHeaders().get("letterId") + " taken off the queue")
            .handle(String.class, (request, headers) -> agent.post().uri("/internal/letters/draft")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(String.class), call -> call.advice(askAgainWhenNothingStarted(retries)))
            .handle(String.class, (answer, headers) -> json.readValue(answer, DraftResult.class)
                .checked((String) headers.get("letterId")).forTheAdviser())
            .handle(Files.outboundGateway(new File(out, "drafts"))
                .fileNameGenerator(message -> message.getHeaders().get("letterId") + ".draft")
                .charset(StandardCharsets.UTF_8.name())
                .fileExistsMode(FileExistsMode.REPLACE))
            .log(message -> "WORKER " + message.getHeaders().get("letterId") + " draft written")
            .nullChannel();
    }

    /**
     * Lecture 17.4's retry, in Spring Integration's terms, around the call to the agent only: asked
     * again only when nothing was started, with waits of about 2, 4 and 8 seconds and then 10, spread
     * at random. Every step runs on the listener's thread, so the message is still unacknowledged while
     * it waits, and still counts toward the two at once.
     */
    static RequestHandlerRetryAdvice askAgainWhenNothingStarted(int retries) {
        var advice = new RequestHandlerRetryAdvice();
        advice.setRetryPolicy(RetryPolicy.builder().maxRetries(retries).delay(Duration.ofSeconds(2)).multiplier(2)
            .maxDelay(Duration.ofSeconds(10)).jitter(Duration.ofMillis(500)).predicate(NotStarted::test).build());
        return advice;
    }

    /**
     * Whatever fails in the flow above, the request, its answer or the file, ends here: one line that
     * lets a person, and most_at_once, see that the message ended, and the message becomes a dead letter.
     */
    @Bean
    IntegrationFlow draftFailures() {
        return IntegrationFlow.from("draftFailed")
            .handle(Throwable.class, (failure, headers) -> {
                Object letterId = failure instanceof MessagingException m && m.getFailedMessage() != null
                        ? m.getFailedMessage().getHeaders().get("letterId") : "?";
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                log.warn("WORKER {} failed: {}", letterId, cause.getMessage());
                throw new AmqpRejectAndDontRequeueException("draft failed", failure);
            })
            .get();
    }
}
