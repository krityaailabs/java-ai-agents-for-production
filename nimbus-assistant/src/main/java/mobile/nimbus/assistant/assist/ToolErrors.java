package mobile.nimbus.assistant.assist;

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

    private static final Logger log = LoggerFactory.getLogger(ToolErrors.class);

    @Override
    public String process(ToolExecutionException exception) {
        Throwable cause = exception.getCause();
        if (cause instanceof ToolRefusal refusal) {
            // Only our own tools throw this, and its message was written for the model to read.
            return refusal.getMessage();
        }
        // Anything else is a fault, not an answer. The details go to our log. The model gets one fixed sentence.
        log.error("Tool {} failed: {}", exception.getToolDefinition().name(), String.valueOf(cause), cause);
        return UNAVAILABLE;
    }
}
