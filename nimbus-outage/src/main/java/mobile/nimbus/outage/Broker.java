package mobile.nimbus.outage;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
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

    static final String LINE_EVENTS = "outage.line-events";

    @Bean
    TopicExchange networkEvents() {
        return new TopicExchange(EXCHANGE);
    }

    /** Our copy of the feed. The broker keeps an event here until this worker says that it is done with it. */
    @Bean
    Queue lineEventsQueue() {
        return new Queue(LINE_EVENTS);
    }

    @Bean
    Binding lineEventsFromTheFeed(Queue lineEventsQueue, TopicExchange networkEvents) {
        return BindingBuilder.bind(lineEventsQueue).to(networkEvents).with("line.#");
    }

    /** The feed sends JSON. A listener method can then ask for a LineEvent and not for bytes. */
    @Bean
    MessageConverter json() {
        return new JacksonJsonMessageConverter();
    }
}
