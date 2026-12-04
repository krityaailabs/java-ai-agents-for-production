package mobile.nimbus.outage;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What this worker needs on the broker. It is declared at start: an exchange, a queue or a
 * binding that is already there, with the same properties, is left as it is.
 */
@Configuration
class Broker {

    /** The network team's exchange. Declared here too, so that the worker can start before the feed does. */
    static final String EXCHANGE = "network.events";

    /** Where the broker puts an event that this worker could not act on. */
    static final String DEAD_EXCHANGE = "outage.dead";

    /** How often the broker hands one event to this worker before it gives up on it. The broker's own number is 20. */
    static final int DELIVERY_LIMIT = 5;

    @Bean
    TopicExchange networkEvents() {
        return new TopicExchange(EXCHANGE);
    }

    /**
     * Our copy of the feed. A quorum queue: it counts how often it has delivered each message,
     * and stops at the limit. What it gives up on goes to the dead-letter exchange, when one is
     * named. With none named, it is deleted.
     * <p>
     * By default a quorum queue hands a dead letter on at most once: if the dead-letter queue does
     * not take it, it is gone. At least once keeps it in this queue until the dead-letter queue has
     * confirmed it. The broker allows that only with the overflow rule reject-publish: a full queue
     * refuses new messages rather than dropping its oldest.
     */
    @Bean
    Queue linesQueue(@Value("${nimbus.outage.lines-queue}") String name,
            @Value("${nimbus.outage.dead-letters:true}") boolean deadLetters) {
        QueueBuilder queue = QueueBuilder.durable(name).quorum().deliveryLimit(DELIVERY_LIMIT);
        if (!deadLetters) {
            return queue.build();
        }
        return queue.deadLetterExchange(DEAD_EXCHANGE)
            .overflow(QueueBuilder.Overflow.rejectPublish)
            .withArgument("x-dead-letter-strategy", "at-least-once")
            .build();
    }

    @Bean
    Binding linesFromTheFeed(Queue linesQueue, TopicExchange networkEvents) {
        return BindingBuilder.bind(linesQueue).to(networkEvents).with("line.#");
    }

    @Bean
    FanoutExchange deadExchange() {
        return new FanoutExchange(DEAD_EXCHANGE);
    }

    /**
     * The dead letters. Nothing listens here. A person looks, and decides. A quorum queue would
     * count every look that puts a message back, and drop the message at its own limit of
     * twenty: this one has no limit.
     */
    @Bean
    Queue deadQueue(@Value("${nimbus.outage.lines-queue}") String name) {
        return QueueBuilder.durable(name + ".dead").quorum().deliveryLimit(-1).build();
    }

    @Bean
    Binding deadLettersOfTheLines(Queue deadQueue, FanoutExchange deadExchange) {
        return BindingBuilder.bind(deadQueue).to(deadExchange);
    }

    /** The feed sends JSON. A listener method can then ask for a LineEvent and not for bytes. */
    @Bean
    MessageConverter json() {
        return new JacksonJsonMessageConverter();
    }
}
