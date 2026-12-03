package mobile.nimbus.tools;

import mobile.nimbus.lines.Customers;
import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.LinesConfiguration;
import mobile.nimbus.lines.Provisioning;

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

    private final Customers customers;

    private final Provisioning provisioning;

    public LineTools(Customers customers, Provisioning provisioning) {
        this.customers = customers;
        this.provisioning = provisioning;
    }

    /** What the tool returns. In this first version it is what the two systems said, in their words. */
    public record LineStatus(String msisdn, String lineStatus) {
    }

    @McpTool(name = "lineStatus", title = "Line status",
            description = "Get the state of the customer's mobile line on the network: whether it works or is barred.",
            generateOutputSchema = true,
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public LineStatus lineStatus(McpMeta meta) {
        int customerId = Caller.customer(meta);
        log.info("TOOL lineStatus() for customer {}, asked by {}", customerId, Caller.host());
        try {
            Customer customer = this.customers.byId(customerId).orElse(null);
            if (customer == null) {
                throw new Refusal("This customer is not known.");
            }
            return new LineStatus(customer.msisdn(), this.provisioning.lineStatus(customer.msisdn()));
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
