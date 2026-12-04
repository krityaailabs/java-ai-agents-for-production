package mobile.nimbus.outage;

import java.time.Instant;

/**
 * One event of the network team's feed: a line lost its tower, or has it back.
 *
 * @param eventId the feed's own id for the event. The same event has the same id, however often it arrives.
 * @param status DOWN or UP
 * @param seq counts the events of one line: 1, 2, 3 and so on
 * @param at when the network saw it
 */
public record LineEvent(String eventId, String line, String tower, String status, int seq, Instant at) {
}
