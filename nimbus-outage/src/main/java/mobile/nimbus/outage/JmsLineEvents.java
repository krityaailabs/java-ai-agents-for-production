package mobile.nimbus.outage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The same worker on JMS, with the profile jms. Spring Boot's listener container works in a
 * local transaction: when this method throws, the message goes back to the broker, which
 * hands it out again, ten times in all unless it is told otherwise, and then moves it to the
 * broker's dead-letter address. In the broker's own configuration, that is one queue, DLQ, for
 * every queue of the broker.
 */
@Component
@Profile("jms")
class JmsLineEvents {

    private static final Logger log = LoggerFactory.getLogger(JmsLineEvents.class);

    static final String QUEUE = "network.line-events";

    private static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();

    private final LineEvents events;

    JmsLineEvents(LineEvents events) {
        this.events = events;
    }

    @JmsListener(destination = QUEUE, concurrency = "${nimbus.outage.jms.concurrency:3}")
    void on(String body, @Header(name = "JMSXDeliveryCount", required = false) Integer deliveries) {
        if (deliveries != null && deliveries > 1) {
            log.info("OUTAGE delivery {} of this message", deliveries);
        }
        this.events.handle(JSON.readValue(body, LineEvent.class));
    }
}
