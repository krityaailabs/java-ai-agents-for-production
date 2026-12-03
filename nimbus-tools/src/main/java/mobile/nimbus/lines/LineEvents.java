package mobile.nimbus.lines;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reads the log of line events in the old database, directly: no service offers it. What is
 * read is a view with five columns, and the names below are the view's. The table behind it has
 * two more columns, a user id and a remark in free text, which this service's user cannot read.
 */
class LineEvents {

    /** One row, as the database has it. evtCd and rsnCd are two letters each; LegacyLines says what they mean. */
    record Event(String evtCd, String rsnCd, LocalDateTime evtTs) {
    }

    private final JdbcClient jdbc;

    LineEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The newest event for a number. Two events of one second are told apart by their id, so the answer is the same every time. */
    Optional<Event> last(String msisdn) {
        return this.jdbc
            .sql("SELECT evt_cd, rsn_cd, evt_ts FROM line_events_for_tools WHERE msisdn = ? ORDER BY evt_ts DESC, evt_id DESC LIMIT 1")
            .param(msisdn)
            .query((row, n) -> new Event(row.getString("evt_cd"), row.getString("rsn_cd"),
                    row.getObject("evt_ts", LocalDateTime.class)))
            .optional();
    }

}
