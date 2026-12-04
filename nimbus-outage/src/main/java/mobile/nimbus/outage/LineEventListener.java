package mobile.nimbus.outage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * Where a message starts work. The container calls this method for each message of the queue.
 * When the method returns, the container tells the broker that the message is done, and the
 * broker deletes it. When the method throws, or the worker dies first, the broker keeps it.
 */
@Component
class LineEventListener {

    private static final Logger log = LoggerFactory.getLogger(LineEventListener.class);

    private final LineEvents events;

    /**
     * For the lectures and the lab: the worker dies after it has acted on this event, before it says so.
     * Only a worker started with the profile lab: the property alone, set by mistake, does nothing.
     */
    private final String powerCutAfter;

    LineEventListener(LineEvents events, Environment environment,
            @Value("${nimbus.outage.lab.power-cut-after:}") String powerCutAfter) {
        this.events = events;
        this.powerCutAfter = environment.matchesProfiles("lab") ? powerCutAfter : "";
    }

    @RabbitListener(queues = Broker.LINE_EVENTS)
    void on(LineEvent event, @Header(AmqpHeaders.REDELIVERED) boolean redelivered) {
        if (redelivered) {
            log.info("OUTAGE {} is delivered again", event.eventId());
        }
        this.events.handle(event);
        if (event.eventId().equals(this.powerCutAfter)) {
            log.error("OUTAGE power cut after {}: the work is done and the broker has not been told", event.eventId());
            // Not an exit: nothing is closed and nothing is told. It is what a machine does that loses its power.
            Runtime.getRuntime().halt(1);
        }
    }
}
