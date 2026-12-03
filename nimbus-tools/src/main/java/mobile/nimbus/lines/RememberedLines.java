package mobile.nimbus.lines;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.ConcurrentHashMap;

import mobile.nimbus.lines.LineAnswer.Known;

/**
 * Remembers the last answer about each customer's line for a short time, so that the second
 * question within a minute does not wait for the network again. Only an answer is remembered,
 * never a failure and never a barred line without its reason, and an answer that is too old is
 * never passed on, whatever happens behind.
 */
class RememberedLines implements Lines {

    /** The most customers kept in memory. Above it the old answers are thrown out, and if that is not enough, all. */
    static final int ROOM = 10_000;

    private final Lines behind;

    private final Duration keep;

    private final InstantSource clock;

    /**
     * The last answer for each customer. Two questions about one customer at the same moment both
     * go to the network: the second does not wait for the first.
     */
    private final ConcurrentHashMap<Integer, Known> remembered = new ConcurrentHashMap<>();

    RememberedLines(Lines behind, Duration keep, InstantSource clock) {
        this.behind = behind;
        this.keep = keep;
        this.clock = clock;
    }

    @Override
    public LineAnswer of(int customerId, Duration callerWaits) {
        Instant now = this.clock.instant();
        Known last = this.remembered.get(customerId);
        if (last != null && fresh(last, now)) {
            return last;
        }
        LineAnswer answer = this.behind.of(customerId, callerWaits);
        if (answer instanceof Known known && !this.keep.isZero() && complete(known)) {
            this.remembered.put(customerId, known);
            if (this.remembered.size() > ROOM) {
                this.remembered.values().removeIf(old -> !fresh(old, now));
                if (this.remembered.size() > ROOM) {
                    // More customers asked within the time than there is room for. Forgetting costs calls, not memory.
                    this.remembered.clear();
                }
            }
        }
        return answer;
    }

    /** How many customers are in memory now. For the tests. */
    int size() {
        return this.remembered.size();
    }

    private boolean fresh(Known answer, Instant now) {
        return answer.asOf().plus(this.keep).isAfter(now);
    }

    /** A barred line without its reason is not kept: the reason is an extra, and the next question may get it. */
    private static boolean complete(Known answer) {
        return answer.line().state() != Line.State.BARRED || answer.line().reason() != Line.Reason.NOT_KNOWN;
    }

}
