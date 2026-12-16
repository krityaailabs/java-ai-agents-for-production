package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;

import mobile.nimbus.assistant.meter.AnswerCache;
import mobile.nimbus.assistant.meter.Routes;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;

/** What the answers from our rules hand to the cache: this reader, these pieces, and the request that would be made. */
class PolicyAnswersCacheTest {

    static final List<Hit> HITS = List.of(new Hit("1", 0.7, "late-payment", "Late payment fee", "Late payment", "2026-01", "PUBLIC",
            "The fee is ₹100."));

    final ChatModel model = mock(ChatModel.class);

    final PolicyIndex index = mock(PolicyIndex.class);

    final AnswerCache cache = mock(AnswerCache.class);

    final PromptFiles prompts = mock(PromptFiles.class);

    PolicyAnswers answers(Routes routes) {
        when(this.model.getOptions()).thenReturn(OpenAiResponsesChatOptions.builder().model("gpt-6-luna").build());
        when(this.index.search(any(), anyInt(), any(), any())).thenReturn(HITS);
        when(this.prompts.text("policy-v4")).thenReturn("Answer only from the extracts. {reader}");
        return new PolicyAnswers(ChatClient.builder(this.model), this.index, this.prompts, "hybrid", 4, "v4", false, true, routes, this.cache,
                "gpt-6-luna");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theCacheIsGivenTheRealReaderTheRealPiecesAndTheRealRequest() {
        answers(new Routes(Map.of())).answer("How much is the fee?", Reader.ADVISER);

        var reader = ArgumentCaptor.forClass(Reader.class);
        var howAsked = ArgumentCaptor.forClass(String.class);
        var pieces = ArgumentCaptor.forClass(List.class);
        var fresh = ArgumentCaptor.forClass(Supplier.class);
        var question = ArgumentCaptor.forClass(String.class);
        verify(this.cache).answer(question.capture(), reader.capture(), howAsked.capture(), pieces.capture(), fresh.capture());
        assertThat(question.getValue()).isEqualTo("How much is the fee?");
        assertThat(reader.getValue()).isEqualTo(Reader.ADVISER);
        assertThat(pieces.getValue()).isEqualTo(HITS);
        assertThat(howAsked.getValue()).startsWith("Answer only from the extracts.").contains("gpt-6-luna");

        // The request of a miss is made from the same three.
        when(this.model.call(any(Prompt.class))).thenThrow(new IllegalStateException("seen"));
        catchThrowable(() -> ((Supplier<Answer>) fresh.getValue()).get());
        var sent = ArgumentCaptor.forClass(Prompt.class);
        verify(this.model).call(sent.capture());
        assertThat(sent.getValue().getContents()).contains("The fee is ₹100.", "How much is the fee?", "call-centre advisers");
    }

    @Test
    void aPolicyRouteWithNothingInItIsNoRoute() {
        answers(new Routes(Map.of("policy", new Routes.Route("", "", null)))).answer("How much is the fee?", Reader.CUSTOMER);

        var howAsked = ArgumentCaptor.forClass(String.class);
        verify(this.cache).answer(any(), any(), howAsked.capture(), any(), any());
        assertThat(howAsked.getValue()).contains("route null");
    }
}
