package mobile.nimbus.outage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What this worker does about one event of the feed. */
@Component
class LineEvents {

    private static final Logger log = LoggerFactory.getLogger(LineEvents.class);

    static final String DOWN_TEXT = "Nimbus Mobile: we have a network fault in your area (%s). "
            + "Calls and data may not work. We are working on it and will text you when it is fixed.";

    private static final Pattern NUMBER = Pattern.compile("[+][0-9]{8,14}");

    private final JdbcClient jdbc;

    private final Sms sms;

    private final boolean rememberEvents;

    LineEvents(JdbcClient jdbc, Sms sms, @Value("${nimbus.outage.remember-events:true}") boolean rememberEvents) {
        this.jdbc = jdbc;
        this.sms = sms;
        this.rememberEvents = rememberEvents;
    }

    /**
     * One transaction: the note that this event has been acted on, and what was done about it.
     * Both are written or neither is. An event that arrives again finds its note and does nothing.
     *
     * @return false when this event had been acted on before
     */
    @Transactional
    boolean handle(LineEvent event) {
        if (this.rememberEvents && !firstTime(event)) {
            log.info("OUTAGE {} has been acted on before, nothing is done", event.eventId());
            return false;
        }
        if (event.status().equals("DOWN")) {
            this.sms.send(number(event.line()), DOWN_TEXT.formatted(event.tower()));
        }
        return true;
    }

    /**
     * The line number of an event, without what the feed sometimes writes behind it. A text that
     * does not begin with a number is returned as it is, and fails where it is used.
     */
    static String number(String line) {
        Matcher number = NUMBER.matcher(line);
        return number.lookingAt() ? number.group() : line;
    }

    /**
     * The primary key decides, not a SELECT before the INSERT: two deliveries at the same moment cannot both win.
     * The note also keeps a fingerprint of what the event said. An id that comes again with other content is a
     * mistake of the feed's: it is not acted on, because its id has been, and the log says so.
     */
    private boolean firstTime(LineEvent event) {
        String fingerprint = fingerprint(event);
        if (this.jdbc.sql("INSERT INTO outage.seen_event (event_id, fingerprint) VALUES (?, ?) ON CONFLICT DO NOTHING")
            .param(event.eventId())
            .param(fingerprint)
            .update() == 1) {
            return true;
        }
        String before = this.jdbc.sql("SELECT fingerprint FROM outage.seen_event WHERE event_id = ?")
            .param(event.eventId())
            .query(String.class)
            .single();
        if (!before.equals(fingerprint)) {
            log.warn("OUTAGE {} came again with other content; the first one was acted on, this one is not", event.eventId());
        }
        return false;
    }

    static String fingerprint(LineEvent event) {
        try {
            byte[] said = event.toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(said));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
