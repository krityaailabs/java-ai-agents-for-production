package mobile.nimbus.tools;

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

    /** What the tool returns: the line in our own words, as text. */
    public record LineStatus(String numberEnding, String state) {
    }

    @McpTool(name = "lineStatus", title = "Line status",
            description = "Get the state of the customer's mobile line: WORKING, BARRED (the network refuses it) or "
                    + "CLOSED (the account was closed). It also returns the last four digits of the number.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public LineStatus lineStatus(McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL lineStatus() for customer {}, asked by {}", customerId, Caller.host());
        // Each way in which this can end has a sentence of its own, written for a model to read. The compiler
        // refuses a switch that leaves one out.
        return switch (this.lines.of(customerId)) {
            case LineAnswer.Known known -> new LineStatus(known.line().numberEnding(), known.line().state().name());
            case LineAnswer.NoSuchCustomer nobody -> throw new Refusal("This customer is not known.");
            case LineAnswer.Busy busy -> throw new Refusal(BUSY);
            case LineAnswer.Unavailable unavailable -> throw new Refusal(BillTools.UNAVAILABLE);
        };
    }

    /** What a caller is told when the network is busy. It says that this passes, and when to ask again. */
    static final String BUSY = "The network's system is busy and did not say. That passes: the customer can ask again "
            + "in a minute. Nobody is told of this question. Do not guess the state of the line.";

}
