package mobile.nimbus.network;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The same feed, as an older system would send it: JMS messages to a queue on an Artemis broker.
 * Only with the profile jms.
 */
@RestController
@Profile("jms")
public class JmsFeed {

    public static final String QUEUE = "network.line-events";

    private static final Pattern LINE = Pattern.compile("\"line\":\"([^\"]*)\"");

    private final JmsTemplate jms;

    /** The events, and the numbers of each line, are the RabbitMQ feed's: one network, whichever broker carries it. */
    private final FeedController feed;

    public JmsFeed(JmsTemplate jms, FeedController feed) {
        this.jms = jms;
        this.feed = feed;
    }

    /**
     * @param grouped with true, each message names its line as its group, JMSXGroupID: the broker
     *        then hands every message of a line to the same consumer, in order
     */
    @PostMapping("/feed/jms/outage")
    public FeedController.Published outage(@RequestParam String tower, @RequestParam(defaultValue = "100") int lines,
            @RequestParam(defaultValue = "a") String run, @RequestParam(defaultValue = "0") int garbled,
            @RequestParam(defaultValue = "false") boolean recover, @RequestParam(defaultValue = "true") boolean grouped) {
        long started = System.nanoTime();
        int published = 0;
        for (String body : this.feed.bodies(tower, lines, run, 0, garbled, 0, recover)) {
            Matcher line = LINE.matcher(body);
            String group = grouped && line.find() ? line.group(1) : null;
            // The send returns when the broker has the message: JMS sends persistent messages and waits by default.
            this.jms.convertAndSend(QUEUE, body, message -> {
                if (group != null) {
                    message.setStringProperty("JMSXGroupID", group);
                }
                return message;
            });
            published++;
        }
        return new FeedController.Published(published, 0, 0, (System.nanoTime() - started) / 1_000_000);
    }
}
