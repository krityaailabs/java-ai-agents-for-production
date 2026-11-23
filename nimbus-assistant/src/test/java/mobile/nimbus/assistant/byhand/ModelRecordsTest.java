package mobile.nimbus.assistant.byhand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Plain unit tests: no Spring, no HTTP. They read the provider's recorded answers from the classpath. */
class ModelRecordsTest {

    private static ModelResponse recorded(String file) throws IOException {
        try (InputStream in = ModelRecordsTest.class.getResourceAsStream("/replay/" + file)) {
            JsonNode body = JdkModelClient.JSON.readTree(in).get("response").get("body");
            return JdkModelClient.JSON.treeToValue(body, ModelResponse.class);
        }
    }

    @Test
    void theJsonLibraryEscapesTheLineBreakThatBrokeTheHandBuiltBody() {
        String json = JdkModelClient.JSON
            .writeValueAsString(ModelRequest.of("gpt-6-luna", RawModelCall.TWO_LINES, RawModelCall.BILL));

        assertThat(json).contains("Nimbus Mobile.\\nReply with one polite sentence").doesNotContain("\n");
    }

    @Test
    void fieldNamesGoOutInSnakeCaseAndAnAbsentCapIsLeftOut() {
        ModelRequest request = ModelRequest.of("gpt-6-luna", RawModelCall.ONE_LINE, RawModelCall.BILL);

        assertThat(JdkModelClient.JSON.writeValueAsString(request)).doesNotContain("max_output_tokens");
        assertThat(JdkModelClient.JSON.writeValueAsString(request.withMaxOutputTokens(64)))
            .contains("\"max_output_tokens\":64");
    }

    @Test
    void aRequestWithNoInputIsRefusedBeforeItCostsACall() {
        assertThatThrownBy(() -> ModelRequest.of("gpt-6-luna", RawModelCall.ONE_LINE, " "))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void atHighEffortTheFirstOutputItemIsReasoningNotTheMessage() throws IOException {
        ModelResponse response = recorded("s02-04-b004f2a1eb547335.json");

        assertThat(response.output()).extracting(ModelResponse.Item::type).containsExactly("reasoning", "message");
        assertThat(response.output().getFirst().content()).isEmpty();
        assertThat(response.text()).contains("470.82");
        assertThat(response.usage().outputTokensDetails().reasoningTokens()).isEqualTo(54);
    }

    @Test
    void anErrorBodyHasNoOutputAndThatIsAnEmptyListNotNull() {
        ModelResponse response = JdkModelClient.JSON.readValue("""
                { "error": { "message": "nope", "type": "invalid_request_error", "param": null, "code": "x" } }
                """, ModelResponse.class);

        assertThat(response.output()).isEmpty();
        assertThat(response.text()).isEmpty();
        assertThat(response.error().code()).isEqualTo("x");
    }

    /** A missing text field arrives as null. A missing number does not arrive as zero: the mapper refuses the body. */
    @Test
    void aMissingNumberIsAnErrorNotAZero() {
        String noOutputTokens = """
                { "status": "completed", "usage": { "input_tokens": 56, "output_tokens_details": { "reasoning_tokens": 0 } } }
                """;

        assertThatThrownBy(() -> JdkModelClient.JSON.readValue(noOutputTokens, ModelResponse.class))
            .hasMessageContaining("Cannot map `null` into type `long`");
    }

    @Test
    void theOutputListCannotBeChangedAfterTheRecordIsBuilt() throws IOException {
        ModelResponse response = recorded("s02-04-b004f2a1eb547335.json");

        assertThatThrownBy(() -> response.output().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
