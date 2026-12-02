package mobile.nimbus.assistant.release;

import java.time.Duration;
import java.util.List;

import com.openai.errors.OpenAIRetryableException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.ExceptionHandler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What closes the gate and what a person is told come from one list. A failure that leaves the
 * provider alone for thirty seconds must not reach the person as a bare server error.
 */
class ProviderDownTest {

    final Provider provider = new Provider(new TestModels.HandClock(), Duration.ofSeconds(30));

    final ProviderDown down = new ProviderDown(this.provider, new SimpleMeterRegistry());

    static final List<RuntimeException> THE_PROVIDERS = List.of(TestModels.status(401), TestModels.status(403),
            TestModels.status(408), TestModels.status(429), TestModels.status(500), TestModels.status(503),
            new OpenAIRetryableException("try again"), (RuntimeException) TestModels.unreachable().getCause());

    @Test
    void everyFailureOfTheProviderHasAHandler() throws Exception {
        Class<?>[] handled = ProviderDown.class.getMethod("unavailable", RuntimeException.class)
            .getAnnotation(ExceptionHandler.class).value();
        for (RuntimeException failure : THE_PROVIDERS) {
            assertThat(Provider.trouble(failure)).as(failure.toString()).isTrue();
            assertThat(handled).as("a handler for " + failure.getClass().getSimpleName())
                .anyMatch(type -> type.isInstance(failure));
        }
    }

    @Test
    void everyFailureOfTheProviderBecomesTheSentenceAndATimeToTryAgain() {
        for (RuntimeException failure : THE_PROVIDERS) {
            var reply = this.down.unavailable(failure);
            assertThat(reply.getStatusCode().value()).as(failure.toString()).isEqualTo(503);
            assertThat(reply.getHeaders().getFirst("Retry-After")).isEqualTo("30");
            assertThat(reply.getBody().answer()).isEqualTo(ProviderDown.SORRY);
        }
        assertThat(this.provider.skipped()).isTrue();
    }

    @Test
    void aRequestThatTheProviderCalledWrongStaysAnErrorAndDoesNotCloseTheGate() {
        for (int status : new int[] { 400, 404, 422 }) {
            RuntimeException ours = TestModels.status(status);
            assertThatThrownBy(() -> this.down.unavailable(ours)).isSameAs(ours);
        }
        assertThat(this.provider.skipped()).isFalse();
    }
}
