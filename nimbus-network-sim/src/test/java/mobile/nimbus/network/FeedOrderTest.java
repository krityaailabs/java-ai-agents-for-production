package mobile.nimbus.network;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The feed numbers the events of each line, and a reader may rely on the feed sending them in
 * that order. This test reads one outage back from a queue of its own and compares the order.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class FeedOrderTest {

    static final RabbitMQContainer RABBIT = new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.2-management"));

    static {
        RABBIT.start();
    }

    @DynamicPropertySource
    static void whereItIs(DynamicPropertyRegistry registry) {
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        registry.add("spring.rabbitmq.virtual-host", () -> "/");
    }

    @Autowired
    FeedController feed;

    @Autowired
    AmqpAdmin admin;

    @Autowired
    RabbitTemplate rabbit;

    @Autowired
    TopicExchange exchange;

    @Test
    void theEventsArriveInTheOrderInWhichTheFeedSentThem() {
        Queue queue = new Queue("order-test", false);
        this.admin.declareQueue(queue);
        Binding binding = BindingBuilder.bind(queue).to(this.exchange).with("line.#");
        this.admin.declareBinding(binding);

        var sent = this.feed.outage("T-4117", 3000, "order", 0, 0, 0, false);
        assertThat(sent.published()).isEqualTo(3000);

        List<String> ids = new ArrayList<>();
        Pattern id = Pattern.compile("\"eventId\":\"([^\"]+)\"");
        Message message;
        while ((message = this.rabbit.receive("order-test")) != null) {
            var found = id.matcher(new String(message.getBody(), StandardCharsets.UTF_8));
            found.find();
            ids.add(found.group(1));
        }
        assertThat(ids).hasSize(3000);
        assertThat(ids).isSortedAccordingTo(String::compareTo);
    }
}
