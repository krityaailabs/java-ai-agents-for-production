package mobile.nimbus.assistant.release;

import java.time.Duration;

import com.openai.core.http.Headers;
import com.openai.errors.BadRequestException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProviderGateTest {

    final TestModels.Model provider = new TestModels.Model("from the provider");

    final TestModels.HandClock clock = new TestModels.HandClock();

    final Provider state = new Provider(this.clock, Duration.ofSeconds(30));

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    final ChatClient client = ChatClient.builder(this.provider).defaultAdvisors(new ProviderGate(this.state, this.meters)).build();

    String ask(String feature) {
        var call = this.client.prompt().user("Can I pause my plan?");
        if (feature != null) {
            call = call.advisors(advisors -> advisors.param(ProviderGate.FEATURE, feature));
        }
        return call.call().content();
    }

    @Test
    void aFailureOfTheProviderLeavesItAloneAndTheNextCallFailsAtOnce() {
        this.provider.failure = TestModels::unreachable;
        assertThatThrownBy(() -> ask("policy-customer")).hasRootCauseInstanceOf(java.net.ConnectException.class);
        assertThat(this.state.skipped()).isTrue();
        this.clock.now = this.clock.now.plusSeconds(20);
        assertThatThrownBy(() -> ask("policy-customer")).isInstanceOfSatisfying(ProviderSkipped.class,
                skipped -> assertThat(skipped.remaining()).isEqualTo(Duration.ofSeconds(10)));
        assertThat(this.provider.received).hasSize(1);
    }

    @Test
    void whenTheTimeIsUpTheProviderIsAskedAgain() {
        this.provider.failure = TestModels::unreachable;
        assertThatThrownBy(() -> ask("policy-customer")).isNotInstanceOf(ProviderSkipped.class);
        this.provider.failure = null;
        this.clock.now = this.clock.now.plusSeconds(31);
        assertThat(ask("policy-customer")).isEqualTo("from the provider");
        assertThat(this.provider.received).hasSize(2);
    }

    @Test
    void aCallThatNamesNoFeatureIsNeitherStoppedNorCounted() {
        this.state.failed();
        assertThat(ask(null)).isEqualTo("from the provider");
        this.provider.failure = TestModels::unreachable;
        this.clock.now = this.clock.now.plusSeconds(31);
        assertThatThrownBy(() -> ask(null)).hasRootCauseInstanceOf(java.net.ConnectException.class);
        assertThat(this.state.skipped()).isFalse();
    }

    @Test
    void aRequestThatTheProviderRefusesAsWrongDoesNotStopTheOthers() {
        this.provider.failure = () -> BadRequestException.builder().headers(Headers.builder().build()).build();
        assertThatThrownBy(() -> ask("policy-customer")).isInstanceOf(BadRequestException.class);
        assertThat(this.state.skipped()).isFalse();
        assertThat(this.meters.counter("nimbus.provider.calls", "outcome", "refused").count()).isEqualTo(1);
    }

    @Test
    void whichAnswersOfTheProviderCountAsItsFailure() {
        for (int status : new int[] { 401, 403, 408, 429, 500, 502, 503, 504 }) {
            assertThat(Provider.trouble(new RuntimeException(TestModels.status(status)))).as("status %d", status).isTrue();
        }
        for (int status : new int[] { 400, 404, 422 }) {
            assertThat(Provider.trouble(new RuntimeException(TestModels.status(status)))).as("status %d", status).isFalse();
        }
        assertThat(Provider.trouble(new com.openai.errors.OpenAIRetryableException("try again"))).isTrue();
        assertThat(Provider.trouble(new RuntimeException(new java.io.IOException("connection reset")))).isTrue();
    }

    @Test
    void aBugOfOursIsNotTheProvidersFailure() {
        this.provider.failure = () -> new IllegalStateException("a bug of ours");
        assertThatThrownBy(() -> ask("policy-customer")).isInstanceOf(IllegalStateException.class);
        assertThat(this.state.skipped()).isFalse();
        assertThat(this.meters.counter("nimbus.provider.calls", "outcome", "refused").count()).isEqualTo(1);
    }

    @Test
    void aClockThatIsSetBackDoesNotKeepTheGateClosed() {
        this.state.failed();
        assertThat(this.state.skipped()).isTrue();

        this.clock.now = this.clock.now.minusSeconds(3_600);

        assertThat(this.state.skipped()).isFalse();
        assertThat(this.state.remaining()).isZero();
    }

    @Test
    void twoCallsThatFailAtTheSameMomentCloseTheGateOnceForOneWindow() throws Exception {
        var together = new java.util.concurrent.CyclicBarrier(2);
        this.provider.failure = () -> {
            try {
                together.await(5, java.util.concurrent.TimeUnit.SECONDS);
            }
            catch (Exception alone) {
                throw new AssertionError("the two calls were not at the provider together", alone);
            }
            return TestModels.unreachable();
        };
        try (var threads = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var one = threads.submit(() -> ask("policy-customer"));
            var two = threads.submit(() -> ask("policy-customer"));
            for (var call : java.util.List.of(one, two)) {
                assertThatThrownBy(call::get).hasRootCauseInstanceOf(java.net.ConnectException.class);
            }
        }
        assertThat(this.state.remaining()).isEqualTo(Duration.ofSeconds(30));
        assertThatThrownBy(() -> ask("policy-customer")).isInstanceOf(ProviderSkipped.class);
        assertThat(this.provider.received).hasSize(2);
    }
}
