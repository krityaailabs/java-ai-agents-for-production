package mobile.nimbus.tools;

import mobile.nimbus.lines.Line;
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
        try {
            Line line = this.lines.of(customerId).orElseThrow(() -> new Refusal("This customer is not known."));
            return new LineStatus(line.numberEnding(), line.state().name());
        }
        catch (Refusal no) {
            throw no;
        }
        catch (RuntimeException failed) {
            // The boundary of section 12: the cause goes to our log, and the caller gets a sentence.
            log.error("TOOL lineStatus failed", failed);
            throw new Refusal(BillTools.UNAVAILABLE);
        }
    }

}
