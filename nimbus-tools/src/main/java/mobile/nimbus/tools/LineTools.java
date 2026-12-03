package mobile.nimbus.tools;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

import mobile.nimbus.lines.Line;
import mobile.nimbus.lines.LineAnswer;
import mobile.nimbus.lines.Lines;
import mobile.nimbus.lines.LinesConfiguration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpMeta;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;

/**
 * The tool for questions about a customer's line: does it work, and if not, why. The answer is
 * in systems that were here long before any assistant; the package mobile.nimbus.lines talks to them.
 */
@Component
@Import(LinesConfiguration.class)
public class LineTools {

    private static final Logger log = LoggerFactory.getLogger(LineTools.class);

    private final Lines lines;

    public LineTools(Lines lines) {
        this.lines = lines;
    }

    /**
     * What the tool returns: the line in our own words, as text.
     *
     * @param reason why a barred line is barred; NONE for a line that is not barred
     * @param barredSince the day a barred line was barred, or an empty text when that is not said
     * @param asOf when the network said so, in UTC. The answer may be up to a minute old.
     */
    public record LineStatus(String numberEnding, String state, String reason, String barredSince, String asOf) {

        static LineStatus of(LineAnswer.Known known) {
            Line line = known.line();
            return new LineStatus(line.numberEnding(), line.state().name(), line.reason().name(),
                    line.since() == null ? "" : line.since().toString(), known.asOf().truncatedTo(ChronoUnit.SECONDS).toString());
        }

    }

    @McpTool(name = "lineStatus", title = "Line status",
            description = "Get the state of the customer's mobile line: WORKING, BARRED (the network refuses it) or "
                    + "CLOSED (the account was closed). For a barred line it returns the reason: UNPAID_BILL, "
                    + "REPORTED_LOST, OWN_REQUEST, ASK_AN_ADVISER (only an adviser may say why) or NOT_KNOWN, and the day "
                    + "it was barred when that may be said. It also returns the last four digits of the number, and "
                    + "the time in UTC at which the network said so.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public LineStatus lineStatus(McpMeta meta) {
        long arrived = System.nanoTime();
        int customerId = Caller.customer(meta);
        log.info("TOOL lineStatus() for customer {}, asked by {}", customerId, Caller.host());
        // Each way in which this can end has a sentence of its own, written for a model to read. The compiler
        // refuses a switch that leaves one out.
        return switch (ask(customerId, Caller.waitsUntil(meta, arrived))) {
            case LineAnswer.Known known -> LineStatus.of(known);
            case LineAnswer.NoSuchCustomer nobody -> throw new Refusal("This customer is not known.");
            case LineAnswer.Busy busy -> throw new Refusal(BUSY);
            case LineAnswer.Unavailable unavailable -> throw new Refusal(BillTools.UNAVAILABLE);
        };
    }

    /** What a caller is told when the network is busy. It says that this passes, and when to ask again. */
    static final String BUSY = "The network's system is busy and did not say. That passes: the customer can ask again "
            + "in a minute. Nobody is told of this question. Do not guess the state of the line.";

    /**
     * Asks within the host's wait when the host says how long it waits (section 17), and within the
     * deadline of the package otherwise. The self-service assistant does not say, so its questions get
     * the deadline, and its own limit is set longer than that.
     */
    private LineAnswer ask(int customerId, long waitsUntil) {
        try {
            if (waitsUntil == Long.MAX_VALUE) {
                return this.lines.of(customerId);
            }
            return this.lines.of(customerId, Duration.ofNanos(waitsUntil - System.nanoTime()));
        }
        catch (RuntimeException bug) {
            // The package promises never to throw. Should a bug of ours break that promise, the boundary of section 12 still holds.
            log.error("TOOL lineStatus failed for customer {}", customerId, bug);
            return new LineAnswer.Unavailable();
        }
    }

}
