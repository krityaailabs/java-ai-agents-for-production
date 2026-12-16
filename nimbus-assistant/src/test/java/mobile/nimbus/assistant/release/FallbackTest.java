package mobile.nimbus.assistant.release;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.openai.core.http.Headers;
import com.openai.errors.BadRequestException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.api.OllamaChatOptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The backup model, in front of the provider's gate, as the service puts them together. */
class FallbackTest {

    record Reply(boolean found, String answer) {
    }

    final TestModels.Model provider = new TestModels.Model("{\"found\": true, \"answer\": \"from the provider\"}");

    final TestModels.Model local = new TestModels.Model("{\"found\": true, \"answer\": \"from the local model\"}");

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    final TestModels.HandClock clock = new TestModels.HandClock();

    ChatClient client(boolean force) {
        var state = new Provider(this.clock, Duration.ofSeconds(30));
        return ChatClient.builder(this.provider)
            .defaultAdvisors(new Fallback(this.local, "small-local", Set.of("policy-adviser"), force, this.meters),
                    new ProviderGate(state, this.meters))
            .build();
    }

    /** A call of the feature that may fall back, or of one that may not. */
    String ask(ChatClient client, boolean listed) {
        String feature = listed ? "policy-adviser" : "policy-customer";
        return client.prompt().user("Can I pause my plan?").advisors(advisors -> advisors.param(ProviderGate.FEATURE, feature)).call().content();
    }

    double fallback(String outcome) {
        var counter = this.meters.find("nimbus.fallback.calls").tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void aListedFeatureIsAnsweredByTheLocalModelWhenTheProviderCannotBeReached() {
        this.provider.failure = TestModels::unreachable;
        assertThat(ask(client(false), true)).contains("from the local model");
        assertThat(fallback("ok")).isEqualTo(1);
    }

    @Test
    void aFeatureThatIsNotListedFailsAsBefore() {
        this.provider.failure = TestModels::unreachable;
        assertThatThrownBy(() -> ask(client(false), false)).hasRootCauseInstanceOf(java.net.ConnectException.class);
        assertThat(this.local.received).isEmpty();
    }

    @Test
    void aCallThatNamesNoFeatureFailsAsBefore() {
        this.provider.failure = TestModels::unreachable;
        assertThatThrownBy(() -> client(false).prompt().user("Can I pause my plan?").call().content())
            .hasRootCauseInstanceOf(java.net.ConnectException.class);
        assertThat(this.local.received).isEmpty();
    }

    @Test
    void aRequestThatTheProviderRefusesAsWrongIsNotSentElsewhere() {
        this.provider.failure = () -> BadRequestException.builder().headers(Headers.builder().build()).build();
        assertThatThrownBy(() -> ask(client(false), true)).isInstanceOf(BadRequestException.class);
        assertThat(this.local.received).isEmpty();
    }

    @Test
    void whileTheProviderIsLeftAloneTheListedFeatureGoesStraightToTheLocalModelAndTheOtherFailsAtOnce() {
        ChatClient client = client(false);
        AtomicInteger asked = new AtomicInteger();
        this.provider.failure = () -> {
            asked.incrementAndGet();
            return TestModels.unreachable();
        };
        ask(client, true);
        this.clock.now = this.clock.now.plusSeconds(29);
        assertThat(ask(client, true)).contains("from the local model");
        assertThatThrownBy(() -> ask(client, false)).isInstanceOf(ProviderSkipped.class);
        assertThat(asked).hasValue(1);
        this.provider.failure = null;
        this.clock.now = this.clock.now.plusSeconds(2);
        assertThat(ask(client, true)).contains("from the provider");
        assertThat(this.local.received).hasSize(2);
    }

    @Test
    void forcedEveryCallOfAListedFeatureGoesToTheLocalModelAndTheProviderIsNotAsked() {
        assertThat(ask(client(true), true)).contains("from the local model");
        assertThat(this.provider.received).isEmpty();
        assertThat(ask(client(true), false)).contains("from the provider");
    }

    @Test
    void theLocalModelGetsItsOwnNameAndTheShapeOfATypedAnswer() {
        this.provider.failure = TestModels::unreachable;
        Reply reply = client(false).prompt()
            .user("Can I pause my plan?")
            .advisors(advisors -> advisors.param(ProviderGate.FEATURE, "policy-adviser"))
            .call()
            .entity(Reply.class, spec -> spec.useProviderStructuredOutput());
        assertThat(reply.answer()).isEqualTo("from the local model");
        var options = (OllamaChatOptions) this.local.received.getFirst().getOptions();
        assertThat(options.getModel()).isEqualTo("small-local");
        assertThat(options.getOutputSchema()).contains("\"found\"").contains("\"answer\"");
    }

    @Test
    void whenTheLocalModelFailsTooTheAnswerIsTheHonest503NotAnError() {
        this.provider.failure = TestModels::unreachable;
        this.local.failure = TestModels::unreachable;
        assertThatThrownBy(() -> ask(client(false), true)).isInstanceOf(BackupDown.class).isInstanceOf(ProviderSkipped.class)
            .hasRootCauseInstanceOf(java.net.ConnectException.class);
        assertThat(fallback("failed")).isEqualTo(1);
    }

    @Test
    void noConfigurationCanSendACustomersQuestionToTheBackup() {
        assertThatThrownBy(() -> new Fallback(this.local, "mistral", java.util.Set.of("policy-adviser", "policy-customer"), false, this.meters))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("policy-customer");
    }
}
