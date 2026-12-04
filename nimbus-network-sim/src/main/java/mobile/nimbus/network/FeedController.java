package mobile.nimbus.network;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Starts an outage on request, so that a lecture or a lab can have the same outage twice.
 * One event for each line. The events of one run are the same every time: the same ids, the
 * same lines, the same times. Only their numbers go on: the network numbers the events of each
 * line, one after the other, and this feed does that for as long as it runs. A feed that is
 * started again starts every line at one again, as a real one may after a restart.
 */
@RestController
public class FeedController {

    /** When every simulated outage begins. A fixed moment, so that a run can be repeated exactly. */
    static final Instant BEGINS = Instant.parse("2026-11-12T09:14:00Z");

    /**
     * @param published events the broker took
     * @param refused events the broker did not take, after the feed had tried each of them again
     * @param triedAgain how often the feed sent an event a second or later time because the broker had refused it
     */
    public record Published(int published, int refused, int triedAgain, long millis) {
    }

    private final RabbitTemplate rabbit;

    /** The number of the last event of each line. */
    private final Map<String, Integer> numbers = new ConcurrentHashMap<>();

    public FeedController(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    /**
     * @param run a name for this outage; it is the beginning of every event id
     * @param lines how many lines lose the tower
     * @param twice the first so many events are published twice, as a publisher does that was not sure
     * @param garbled so many extra events that are not JSON
     * @param tooLong so many extra events whose line number is longer than any line number
     * @param recover with true, every line comes back straight after it went down: two events for each line
     */
    @PostMapping("/feed/outage")
    public Published outage(@RequestParam String tower, @RequestParam(defaultValue = "100") int lines,
            @RequestParam(defaultValue = "a") String run, @RequestParam(defaultValue = "0") int twice,
            @RequestParam(defaultValue = "0") int garbled, @RequestParam(defaultValue = "0") int tooLong,
            @RequestParam(defaultValue = "false") boolean recover) {
        long started = System.nanoTime();
        List<String> bodies = bodies(tower, lines, run, twice, garbled, tooLong, recover);
        int[] counts = publish(tower, bodies);
        return new Published(counts[0], counts[1], counts[2], (System.nanoTime() - started) / 1_000_000);
    }

    /** The events of one outage, in the order in which the feed sends them. */
    List<String> bodies(String tower, int lines, String run, int twice, int garbled, int tooLong, boolean recover) {
        var bodies = new ArrayList<String>();
        for (int n = 1; n <= lines; n++) {
            String line = line(tower, n);
            int down = next(line);
            bodies.add(event(run, tower, line, n, "DOWN", down));
            if (n <= twice) {
                // The same event again: the same id and the same number.
                bodies.add(event(run, tower, line, n, "DOWN", down));
            }
            if (recover) {
                bodies.add(event(run, tower, line, n, "UP", next(line)));
            }
        }
        for (int n = 1; n <= garbled; n++) {
            bodies.add("line down " + tower + " #" + n + " (sent by the old alarm script)");
        }
        for (int n = 1; n <= tooLong; n++) {
            String line = line(tower, lines + n) + " (second SIM of the same customer)";
            bodies.add(event(run, tower, line, lines + n, "DOWN", next(line)));
        }
        return bodies;
    }

    /** The next number of a line's events. */
    int next(String line) {
        return this.numbers.merge(line, 1, Integer::sum);
    }

    /**
     * The number of the n-th line of a tower. The tower's digits are in it, so two towers never
     * share a line, and the same tower's lines are the same numbers in every run.
     */
    static String line(String tower, int n) {
        return "+91" + tower.replaceAll("[^0-9]", "") + "%06d".formatted(n);
    }

    static String event(String run, String tower, String line, int n, String status, int seq) {
        // The time of an event is its place in the outage: the same event has the same time in every run.
        Instant at = BEGINS.plusMillis(n).plusSeconds(status.equals("UP") ? 60 : 0);
        return "{\"eventId\":\"%s-%s-%06d-%s\",\"line\":\"%s\",\"tower\":\"%s\",\"status\":\"%s\",\"seq\":%d,\"at\":\"%s\"}"
            .formatted(run, tower, n, status, line, tower, status, seq, at);
    }

    /**
     * Sends the events and waits for the broker's word on each. An event that the broker refuses
     * is sent again after a short wait, five times at most. All the events of one try go out on
     * one channel: the template takes a channel from a cache for each send, and two channels
     * can reach the broker in either order, so the numbers of a line would arrive swapped.
     */
    private int[] publish(String tower, List<String> bodies) {
        int published = 0;
        int refused = 0;
        int triedAgain = 0;
        List<String> open = bodies;
        for (int attempt = 0; attempt <= 5 && !open.isEmpty(); attempt++) {
            if (attempt > 0) {
                triedAgain += open.size();
                pause(200L * attempt);
            }
            var sent = new ArrayList<CorrelationData>();
            List<String> these = open;
            this.rabbit.invoke(channel -> {
                for (String body : these) {
                    Message message = MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                        .setContentType("application/json")
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .build();
                    var one = new CorrelationData();
                    channel.send(NetworkApplication.EXCHANGE, "line." + tower, message, one);
                    sent.add(one);
                }
                return null;
            });
            var again = new ArrayList<String>();
            for (int n = 0; n < sent.size(); n++) {
                if (confirmed(sent.get(n))) {
                    published++;
                }
                else {
                    again.add(open.get(n));
                }
            }
            open = again;
        }
        refused = open.size();
        return new int[] { published, refused, triedAgain };
    }

    private static boolean confirmed(CorrelationData one) {
        try {
            return one.getFuture().get(30, TimeUnit.SECONDS).ack();
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
        catch (Exception noWord) {
            return false;
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
