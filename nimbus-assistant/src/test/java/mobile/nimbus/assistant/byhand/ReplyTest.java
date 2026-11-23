package mobile.nimbus.assistant.byhand;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import mobile.nimbus.assistant.byhand.ModelResponse.Content;
import mobile.nimbus.assistant.byhand.ModelResponse.Item;
import mobile.nimbus.assistant.byhand.ModelResponse.Usage;
import org.junit.jupiter.api.Test;

/** How a provider's answer becomes one of the four replies. No Spring, no HTTP. */
class ReplyTest {

    private static final Usage USAGE = new Usage(56, 29, new ModelResponse.OutputTokensDetails(0));

    @Test
    void anErrorBodyIsAFailedReplyThatKeepsTheProvidersStatusAndWords() {
        var body = new ModelResponse(null, null, null, null, null,
                new ModelResponse.ApiError("Invalid 'max_output_tokens'", "invalid_request_error", null, null));

        assertThat(JdkModelClient.toReply(400, body)).isEqualTo(new Reply.Failed(400, "Invalid 'max_output_tokens'"));
    }

    @Test
    void anIncompleteAnswerIsCutOffAndKeepsWhatWasSpent() {
        var body = new ModelResponse("resp_1", "incomplete", new ModelResponse.IncompleteDetails("max_output_tokens"),
                List.of(new Item("reasoning", List.of())), new Usage(56, 16, new ModelResponse.OutputTokensDetails(16)),
                null);

        assertThat(JdkModelClient.toReply(200, body)).isEqualTo(new Reply.CutOff("max_output_tokens", 16));
    }

    /**
     * We have not seen this model refuse anything in this course. The shape below is the one the
     * provider's reference gives: a content part of type refusal.
     */
    @Test
    void aMessageWhoseContentIsARefusalIsARefusedReply() {
        var body = new ModelResponse("resp_2", "completed", null,
                List.of(new Item("message", List.of(new Content("refusal", null, "I can't help with that.")))), USAGE,
                null);

        assertThat(JdkModelClient.toReply(200, body)).isEqualTo(new Reply.Refused("I can't help with that."));
    }

    @Test
    void aCompletedAnswerCarriesItsTextAndItsTokenCounts() {
        var body = new ModelResponse("resp_3", "completed", null,
                List.of(new Item("message", List.of(new Content("output_text", "Please pay 470.82 INR.", null)))),
                USAGE, null);

        assertThat(JdkModelClient.toReply(200, body)).isEqualTo(new Reply.Answer("Please pay 470.82 INR.", 56, 29));
    }

    @Test
    void aFailureWithNoStatusReadsDifferentlyFromOneTheProviderSent() {
        assertThat(Outcomes.describe(new Reply.Failed(0, "HttpTimeoutException: request timed out")))
            .startsWith("NO REPLY");
        assertThat(Outcomes.describe(new Reply.Failed(400, "bad"))).isEqualTo("FAILED   HTTP 400: bad");
    }
}
