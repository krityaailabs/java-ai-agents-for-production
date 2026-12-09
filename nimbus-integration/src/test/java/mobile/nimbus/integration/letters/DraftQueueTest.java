package mobile.nimbus.integration.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * The route puts draftable letters on a queue and goes on; the worker drafts them, two at a time.
 * Against a real broker in a container, and a stand-in for the agent that takes half a second.
 */
@Testcontainers
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = { "nimbus.letters.drafts=queue",
    "nimbus.letters.workers=2", "nimbus.letters.worker-timeout=30s" })
class DraftQueueTest {

    @Container
    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.2-management");

    static final StubAgent AGENT = StubAgent.start();

    static final Folders FOLDERS = new Folders();

    @DynamicPropertySource
    static void folders(DynamicPropertyRegistry properties) {
        properties.add("nimbus.letters.inbox", () -> FOLDERS.inbox().toString());
        properties.add("nimbus.letters.out", () -> FOLDERS.out().toString());
        properties.add("nimbus.letters.assistant", AGENT::address);
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Autowired
    RabbitTemplate rabbit;

    @Test
    void theLettersAreWithTheirTeamBeforeTheirDraftsAndNoMoreThanTwoDraftsRunAtOnce() throws Exception {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"billing","customerId":1042,"billId":null,"question":"Is my bill paid?","dropped":[]}""");
        AGENT.answers.put("/internal/letters/draft", """
                {"letterId":"$letterId","customerId":1042,"stop":"ANSWERED","answer":"Paid.","modelCalls":2,"toolCalls":1,"millis":500,"repeat":false}""");
        // No draft is answered until every letter is with its team: the route must not wait for one.
        CountDownLatch gate = new CountDownLatch(1);
        AGENT.gates.put("/internal/letters/draft", gate);
        long before = AGENT.count("/internal/letters/draft");
        try {
            for (String id : List.of("L-q1", "L-q2", "L-q3", "L-q4", "L-q5", "L-q6")) {
                FOLDERS.drop(id, "Is my bill paid? Customer 1042.");
            }

            Folders.waitFor(() -> FOLDERS.in("billing").size() == 6, Duration.ofSeconds(20));
            Folders.waitFor(() -> AGENT.count("/internal/letters/draft") - before >= 2, Duration.ofSeconds(10));
            Thread.sleep(500);
            // Two consumers, each with one message in hand: the other four wait on the queue.
            assertThat(AGENT.count("/internal/letters/draft") - before).isEqualTo(2);
            assertThat(FOLDERS.in("drafts")).isEmpty();
        }
        finally {
            gate.countDown();
            AGENT.gates.remove("/internal/letters/draft");
        }
        Folders.waitFor(() -> FOLDERS.in("drafts").size() == 6, Duration.ofSeconds(20));

        assertThat(AGENT.mostAtOnce.get("/internal/letters/draft").get()).isEqualTo(2);
        assertThat(FOLDERS.in("drafts")).containsExactly("L-q1.draft", "L-q2.draft", "L-q3.draft", "L-q4.draft", "L-q5.draft", "L-q6.draft");
    }

    @Test
    void anAgentThatIsBusyOnceIsAskedAgainAndTheDraftIsWritten() {
        AGENT.answers.put("/internal/letters/draft", """
                {"letterId":"$letterId","customerId":1042,"stop":"ANSWERED","answer":"Paid.","modelCalls":2,"toolCalls":1,"millis":500,"repeat":false}""");
        AGENT.busyFor.put("/internal/letters/draft", new AtomicInteger(1));
        long before = AGENT.count("/internal/letters/draft");

        this.rabbit.convertAndSend(DraftQueue.EXCHANGE, DraftQueue.ROUTING_KEY,
                "{\"letterId\":\"L-busy-once\",\"customerId\":1042,\"question\":\"Is my bill paid?\"}");

        // The worker waits about two seconds before it asks again.
        Folders.waitFor(() -> FOLDERS.in("drafts").contains("L-busy-once.draft"), Duration.ofSeconds(15));
        // The other tests of this class look at the whole drafts folder: this draft leaves it again.
        var draft = FOLDERS.out().resolve("drafts").resolve("L-busy-once.draft").toFile();
        Folders.waitFor(() -> draft.delete() || !draft.exists(), Duration.ofSeconds(5));
        assertThat(AGENT.count("/internal/letters/draft") - before).isEqualTo(2);
        assertThat(this.rabbit.receive(DraftQueue.DEAD, 500)).isNull();
    }

    // 500: the agent failed. 409: another request is drafting the letter and did not finish in time.
    // 200 with an answer that is not a draft: the worker fails after the request.
    @ParameterizedTest
    @CsvSource({ "L-dead-500, 500, {}", "L-dead-409, 409, {}", "L-dead-200, 200, not a draft" })
    void aDraftThatFailsIsADeadLetterAndIsNotAskedForAgain(String letterId, int status, String answer) throws Exception {
        AGENT.answers.put("/internal/letters/draft|" + letterId, answer);
        AGENT.delays.put("/internal/letters/draft", 0L);
        AGENT.statuses.put("/internal/letters/draft", status);
        long before = AGENT.count("/internal/letters/draft");
        try {
            this.rabbit.convertAndSend(DraftQueue.EXCHANGE, DraftQueue.ROUTING_KEY,
                    "{\"letterId\":\"" + letterId + "\",\"customerId\":1042,\"question\":\"Is my bill paid?\"}");

            Message dead = this.rabbit.receive(DraftQueue.DEAD, 10_000);

            assertThat(dead).isNotNull();
            assertThat(new String(dead.getBody())).contains(letterId);
            assertThat(FOLDERS.in("drafts")).doesNotContain(letterId + ".draft");
            Thread.sleep(1000);
            assertThat(AGENT.count("/internal/letters/draft") - before).isEqualTo(1);
        }
        finally {
            AGENT.statuses.remove("/internal/letters/draft");
        }
    }
}
