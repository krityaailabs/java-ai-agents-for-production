package mobile.nimbus.outage;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * The text that the customers of an incident get. It is written here, by code, from the
 * fields of the assessment, and never by the model: forty thousand people read it, and nobody
 * reads it first.
 */
final class Notices {

    static final String PLANNED = "Nimbus Mobile: planned work on our network in your area (%s) stops calls and data "
            + "until %s UTC. Nothing is wrong with your phone.";

    static final String FAULT_WITH_ESTIMATE = "Nimbus Mobile: a fault on our network in your area (%s) has cut calls "
            + "and data. Our engineers expect to fix it in about %s. We will text you when it is fixed.";

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);

    private Notices() {
    }

    /**
     * @param assessment null when there is none
     */
    static String of(String tower, Assessor.Assessment assessment) {
        if (assessment == null || assessment.areas() == null || assessment.areas().isEmpty()) {
            return LineEvents.DOWN_TEXT.formatted(tower);
        }
        String areas = String.join(", ", assessment.areas());
        if ("PLANNED_WORK".equals(assessment.kind()) && assessment.plannedUntil() != null) {
            return PLANNED.formatted(areas, HOUR.format(Instant.parse(assessment.plannedUntil())));
        }
        if ("FAULT".equals(assessment.kind()) && assessment.etaMinutes() != null) {
            return FAULT_WITH_ESTIMATE.formatted(areas, duration(assessment.etaMinutes()));
        }
        // A fault without an estimate and an outage nobody can name get the same text: the customer can do nothing different.
        return LineEvents.DOWN_TEXT.formatted(areas);
    }

    private static String duration(int minutes) {
        if (minutes % 60 == 0) {
            return minutes == 60 ? "one hour" : (minutes / 60) + " hours";
        }
        return minutes + " minutes";
    }
}
