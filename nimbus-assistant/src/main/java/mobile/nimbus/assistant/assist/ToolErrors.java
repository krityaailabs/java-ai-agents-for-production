package mobile.nimbus.assistant.assist;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.stereotype.Component;

/**
 * Decides what the model is told when a tool throws. Whatever this returns is sent to the
 * provider as the tool's result, so it must not contain anything we would not put in a prompt.
 */
@Component
public class ToolErrors implements ToolExecutionExceptionProcessor {

    static final String UNAVAILABLE = "The billing system cannot be reached at the moment. "
            + "Tell the adviser so, and suggest trying again in a minute. Do not guess any bill details.";

    /** The sentence with which the tools server says that it could not get the data. It is in the server's contract. */
    static final String SERVER_COULD_NOT_FETCH = "This information cannot be fetched at the moment. Do not guess it.";

    /**
     * Spring AI 2.1.0 reports a tool error from an MCP server as an IllegalStateException whose
     * message is "Error calling tool: " and the content of the result, printed. The text of the
     * tool is in there and nowhere else, so it is cut out of the message.
     */
    private static final Pattern TEXT_OF_AN_MCP_TOOL_ERROR = Pattern
        .compile("^Error calling tool: \\[TextContent\\[annotations=[^,]*, text=(.*?), meta=", Pattern.DOTALL);

    /** What a tool on the tools server said in its error result, or null if the cause is something else. */
    static String saidByAToolOnTheServer(Throwable cause) {
        if (!(cause instanceof IllegalStateException) || cause.getMessage() == null) {
            return null;
        }
        Matcher text = TEXT_OF_AN_MCP_TOOL_ERROR.matcher(cause.getMessage());
        return text.find() ? text.group(1).strip() : null;
    }

    private static final Logger log = LoggerFactory.getLogger(ToolErrors.class);

    @Override
    public String process(ToolExecutionException exception) {
        Throwable cause = exception.getCause();
        if (cause instanceof ToolRefusal refusal) {
            // Only our own tools throw this, and its message was written for the model to read.
            return refusal.getMessage();
        }
        String said = saidByAToolOnTheServer(cause);
        if (said != null && !said.equals(SERVER_COULD_NOT_FETCH)) {
            // A tool on the tools server said no. Its sentence was written for a model too.
            return said;
        }
        // Anything else is a fault, not an answer. The details go to our log. The model gets one fixed sentence.
        log.error("Tool {} failed: {}", exception.getToolDefinition().name(), String.valueOf(cause), cause);
        return UNAVAILABLE;
    }
}
