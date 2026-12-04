package mobile.nimbus.network;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The same feed, as it would be if the network team ran Kafka: the events go to a topic with
 * three partitions, which the team owns and declares. Only with the profile kafka.
 */
@RestController
@Profile("kafka")
public class KafkaFeed {

    public static final String TOPIC = "network.line-events";

    private static final Pattern LINE = Pattern.compile("\"line\":\"([^\"]*)\"");

    private final KafkaTemplate<String, String> kafka;

    /** The events, and the numbers of each line, are the RabbitMQ feed's: one network, whichever broker carries it. */
    private final FeedController feed;

    public KafkaFeed(KafkaTemplate<String, String> kafka, FeedController feed) {
        this.kafka = kafka;
        this.feed = feed;
    }

    @Bean
    static NewTopic lineEventsTopic() {
        return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build();
    }

    /**
     * @param keyed with true, each event has its line as its key, and Kafka puts every event of a
     *        line into the same partition. With false, it has no key.
     * @param later with true, the tower comes back after all its lines have gone down: every UP
     *        event is sent after every DOWN event
     */
    @PostMapping("/feed/kafka/outage")
    public FeedController.Published outage(@RequestParam String tower, @RequestParam(defaultValue = "100") int lines,
            @RequestParam(defaultValue = "a") String run, @RequestParam(defaultValue = "0") int garbled,
            @RequestParam(defaultValue = "false") boolean recover, @RequestParam(defaultValue = "true") boolean keyed,
            @RequestParam(defaultValue = "false") boolean later) {
        long started = System.nanoTime();
        var sent = new ArrayList<CompletableFuture<?>>();
        List<String> bodies = this.feed.bodies(tower, lines, run, 0, garbled, 0, recover);
        if (later) {
            var downFirst = new ArrayList<String>(bodies.stream().filter(body -> !body.contains("\"status\":\"UP\"")).toList());
            downFirst.addAll(bodies.stream().filter(body -> body.contains("\"status\":\"UP\"")).toList());
            bodies = downFirst;
        }
        for (String body : bodies) {
            Matcher line = LINE.matcher(body);
            sent.add(this.kafka.send(TOPIC, keyed && line.find() ? line.group(1) : null, body));
        }
        int published = 0;
        for (CompletableFuture<?> one : sent) {
            try {
                one.get(30, TimeUnit.SECONDS);
                published++;
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
            catch (Exception refused) {
                // Counted below as not published.
            }
        }
        return new FeedController.Published(published, sent.size() - published, 0, (System.nanoTime() - started) / 1_000_000);
    }

    /** For a test: what the feed would send. */
    static List<String> bodies(String tower, int lines, String run) {
        return new FeedController(null).bodies(tower, lines, run, 0, 0, 0, true);
    }
}
