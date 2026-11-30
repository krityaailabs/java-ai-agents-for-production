package mobile.nimbus.assistant.guard;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The kill switches. Each one is a name, and its position is the last row written for that name in
 * PostgreSQL, so every instance of the service reads the same position, and the table keeps who
 * pressed what, when and why. schema.sql writes a first row for each name, on, when there is none;
 * a name that has no row at all counts as off.
 * <ul>
 * <li>{@code model}: every address of this service that is not marked {@link WorksWithoutAModel} answers 503, whichever
 * client it calls the model with; and every model call of the hand-written loops is refused, so a run of the
 * self-service assistant or the credit agent that is going on stops before its next call. A request that is
 * going on through the framework's client (the adviser's assistant, the policy answers, the supervisor of
 * the team) is not stopped: it makes the calls it has left.</li>
 * <li>{@code selfservice}: new questions to the self-service assistant.</li>
 * <li>{@code credits}: new requests for a credit, and every model call of the credit agent.</li>
 * </ul>
 * People's decisions are not switched off: an adviser's yes is still written, and the customer then
 * gets a sentence of ours instead of one from the model.
 */
@Component
public class Switches {

    private static final Logger log = LoggerFactory.getLogger(Switches.class);

    public static final String MODEL = "model";

    public static final String SELF_SERVICE = "selfservice";

    public static final String CREDITS = "credits";

    public static final List<String> NAMES = List.of(MODEL, SELF_SERVICE, CREDITS);

    /**
     * Where a switch stands.
     *
     * @param by who pressed it: the login in the token of the request; null for a switch nobody has pressed
     */
    public record Position(String name, boolean on, String reason, String by, Instant at) {
    }

    /** The last position read from the table, and when. */
    private record Known(boolean on, Instant readAt) {
    }

    private final JdbcClient jdbc;

    private final Clock clock;

    private final Duration trustFor;

    private final Map<String, Known> known = new ConcurrentHashMap<>();

    /** How long one read of the table may take. A database that answers slowly is a database that cannot be read. */
    private final Duration readWithin;

    @Autowired
    public Switches(JdbcClient jdbc, @Value("${nimbus.guard.switches.trust-for}") Duration trustFor,
            @Value("${nimbus.guard.switches.read-within}") Duration readWithin) {
        this(jdbc, trustFor, readWithin, Clock.systemUTC());
    }

    Switches(JdbcClient jdbc, Duration trustFor, Duration readWithin, Clock clock) {
        this.jdbc = jdbc;
        this.trustFor = trustFor;
        this.readWithin = readWithin;
        this.clock = clock;
    }

    /**
     * Read from the table every time: a switch that is pressed counts from the next question on, on
     * every instance. When the table cannot be read, or does not answer within {@code read-within},
     * the last position read counts for a short while, and after that the switch counts as off. A
     * switch that cannot be read is not trusted to be on.
     */
    public boolean on(String name) {
        Instant now = this.clock.instant();
        // The read runs on a thread of its own, so that a database that hangs cannot hang the caller with it.
        Future<Boolean> reading = READS.submit(() -> latest(name).map(Position::on).orElse(false));
        try {
            boolean on = reading.get(this.readWithin.toMillis(), TimeUnit.MILLISECONDS);
            this.known.put(name, new Known(on, now));
            return on;
        }
        catch (ExecutionException | TimeoutException unreadable) {
            reading.cancel(true);
            Known last = this.known.get(name);
            boolean on = last != null && last.on() && Duration.between(last.readAt(), now).compareTo(this.trustFor) <= 0;
            String why = unreadable instanceof TimeoutException ? "no answer within " + this.readWithin.toMillis() + " ms"
                    : unreadable.getCause().getClass().getSimpleName();
            log.error("SWITCH {} cannot be read ({}); it counts as {}", name, why, on ? "on, as last read" : "off");
            return on;
        }
        catch (InterruptedException interrupted) {
            reading.cancel(true);
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static final ExecutorService READS = Executors.newVirtualThreadPerTaskExecutor();

    public Position press(String name, boolean on, String reason, String by) {
        var position = new Position(name, on, reason, by, this.clock.instant());
        this.jdbc.sql("INSERT INTO asst_switch (name, turned_on, reason, by_whom, at) VALUES (?, ?, ?, ?, ?)")
            .params(name, on, reason, by, Timestamp.from(position.at()))
            .update();
        log.warn("SWITCH {} {} by {}: {}", name, on ? "ON" : "OFF", by, reason);
        return position;
    }

    public List<Position> all() {
        return NAMES.stream().map(name -> latest(name).orElse(new Position(name, false, "no row: counts as off", null, null))).toList();
    }

    private Optional<Position> latest(String name) {
        return this.jdbc.sql("SELECT name, turned_on, reason, by_whom, at FROM asst_switch WHERE name = ? ORDER BY id DESC LIMIT 1")
            // The database is asked to give up too, so that a read that hangs does not hold a connection for ever.
            .withQueryTimeout(1)
            .param(name)
            .query((row, n) -> new Position(row.getString("name"), row.getBoolean("turned_on"), row.getString("reason"),
                    row.getString("by_whom"), row.getTimestamp("at").toInstant()))
            .optional();
    }

    /**
     * A model whose every call first asks the switch with this name. Give it the model that the service is given,
     * which asks the switch for every model itself.
     */
    public Model guarded(String name, Model model) {
        return (instructions, conversation, tools, timeout) -> on(name) ? model.call(instructions, conversation, tools, timeout)
                : Reply.offBySwitch();
    }

}
