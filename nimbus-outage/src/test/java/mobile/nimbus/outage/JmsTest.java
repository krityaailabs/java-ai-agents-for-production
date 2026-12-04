package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.jms.TextMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** The worker on JMS, against the Artemis image with its own configuration. */
@SpringBootTest(properties = "nimbus.outage.keep-order=false")
@ActiveProfiles("jms")
class JmsTest extends WithBrokerAndDatabase {

    @SuppressWarnings("resource")
    static final GenericContainer<?> ARTEMIS = new GenericContainer<>("apache/artemis:2.57.0").withExposedPorts(61616)
        .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1));

    static {
        ARTEMIS.start();
    }

    @DynamicPropertySource
    static void whereArtemisIs(DynamicPropertyRegistry registry) {
        registry.add("spring.artemis.broker-url", () -> "tcp://" + ARTEMIS.getHost() + ":" + ARTEMIS.getMappedPort(61616));
    }

    @Autowired
    JmsTemplate jms;

    private static String event(String id, String line, String status, int seq) {
        return "{\"eventId\":\"%s\",\"line\":\"%s\",\"tower\":\"T-6001\",\"status\":\"%s\",\"seq\":%d,\"at\":\"2026-11-12T09:14:00Z\"}"
            .formatted(id, line, status, seq);
    }

    private void send(String body, String group) {
        this.jms.convertAndSend(JmsLineEvents.QUEUE, body, message -> {
            if (group != null) {
                message.setStringProperty("JMSXGroupID", group);
            }
            return message;
        });
    }

    @Test
    void withTheLineAsGroupEveryLineEndsUpAlthoughThreeConsumersRead() {
        for (int n = 1; n <= 300; n++) {
            String line = "+9155560%05d".formatted(n);
            send(event("j-" + n + "-D", line, "DOWN", 1), line);
            send(event("j-" + n + "-U", line, "UP", 2), line);
        }

        await(() -> count("SELECT count(*) FROM outage.seen_event WHERE event_id LIKE 'j-%'") == 600);
        assertThat(count("SELECT count(*) FROM outage.line_state WHERE line LIKE '+9155560%' AND status = 'UP'")).isEqualTo(300);
    }

    @Test
    void aMessageThatIsNotJsonEndsInTheBrokersOneDeadLetterQueue() throws Exception {
        send("line down T-6001 (jms poison test)", null);

        this.jms.setReceiveTimeout(20_000);
        var dead = (TextMessage) this.jms.receiveSelected("DLQ", "_AMQ_ORIG_QUEUE = '" + JmsLineEvents.QUEUE + "'");

        assertThat(dead).isNotNull();
        assertThat(dead.getText()).isEqualTo("line down T-6001 (jms poison test)");
        // The copy in DLQ is a new message to whoever reads it there: its count of deliveries starts again.
        assertThat(dead.getIntProperty("JMSXDeliveryCount")).isEqualTo(1);
    }
}
