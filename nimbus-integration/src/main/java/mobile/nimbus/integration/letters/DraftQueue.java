package mobile.nimbus.integration.letters;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * The queue between the route and the agent. The route puts a letter on it and goes on with the
 * next one; the worker takes it off when it has room. A message the worker cannot finish goes to
 * the dead-letter queue, where a person finds it: the section on brokers and events moves dead
 * letters into a table and sends back the ones worth another try.
 *
 * A quorum queue with a delivery limit, as in that section: a message whose worker died while it
 * held it is handed out again, at most five more times, and then it is a dead letter too.
 */
@Configuration
@Profile("!window")
@ConditionalOnProperty(name = "nimbus.letters.drafts", havingValue = "queue")
public class DraftQueue {

    public static final String EXCHANGE = "letters";

    public static final String ROUTING_KEY = "drafts";

    public static final String QUEUE = "letters.drafts";

    public static final String DEAD = "letters.drafts.dead";

    static final int DELIVERY_LIMIT = 5;

    @Bean
    Declarables lettersOnTheBroker() {
        DirectExchange letters = new DirectExchange(EXCHANGE);
        DirectExchange dead = new DirectExchange(EXCHANGE + ".dead");
        Queue drafts = QueueBuilder.durable(QUEUE).quorum().deliveryLimit(DELIVERY_LIMIT)
            .deadLetterExchange(dead.getName()).deadLetterRoutingKey(ROUTING_KEY).build();
        Queue deadDrafts = QueueBuilder.durable(DEAD).build();
        Binding toDrafts = BindingBuilder.bind(drafts).to(letters).with(ROUTING_KEY);
        Binding toDead = BindingBuilder.bind(deadDrafts).to(dead).with(ROUTING_KEY);
        return new Declarables(letters, dead, drafts, deadDrafts, toDrafts, toDead);
    }
}
