package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import io.modelcontextprotocol.modern.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;

/**
 * What the model is told when a tool on the tools server answers with an error. Spring AI's MCP
 * client reports such an answer as an exception with the content printed into its message. These
 * tests build that message from the library's own class, so an upgrade that prints it differently
 * fails here and not in front of an adviser.
 */
class ServerToolErrorsTest {

    private final ToolErrors errors = new ToolErrors();

    private static ToolExecutionException asTheClientReports(String textOfTheTool) {
        List<Object> content = List.of(TextContent.builder(textOfTheTool).build());
        ToolDefinition bill = ToolDefinition.builder().name("bill").description("One bill").inputSchema("{}").build();
        return new ToolExecutionException(bill, new IllegalStateException("Error calling tool: " + content));
    }

    @Test
    void aRefusalOfAServerToolReachesTheModelInTheToolsOwnWords() {
        String told = this.errors.process(asTheClientReports("This customer has no bill with id 90102\r\n"));

        assertThat(told).isEqualTo("This customer has no bill with id 90102");
    }

    @Test
    void aSentenceWithCommasAndBracketsIsNotCutShort() {
        String told = this.errors.process(asTheClientReports("count must be between 1 and 3, but was 9 [of 3]"));

        assertThat(told).isEqualTo("count must be between 1 and 3, but was 9 [of 3]");
    }

    @Test
    void whenTheServerCouldNotFetchTheModelGetsOurOwnSentenceForAFault() {
        String told = this.errors.process(asTheClientReports(ToolErrors.SERVER_COULD_NOT_FETCH));

        assertThat(told).isEqualTo(ToolErrors.UNAVAILABLE);
    }

    @Test
    void anyOtherFailureIsStillAFault() {
        ToolDefinition bill = ToolDefinition.builder().name("bill").description("One bill").inputSchema("{}").build();

        String told = this.errors.process(new ToolExecutionException(bill, new IllegalStateException("Connection refused")));

        assertThat(told).isEqualTo(ToolErrors.UNAVAILABLE);
    }

}
