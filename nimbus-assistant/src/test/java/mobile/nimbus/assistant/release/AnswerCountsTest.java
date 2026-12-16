package mobile.nimbus.assistant.release;

import java.net.URI;
import java.util.List;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;

/** What leaves the service after the backup model answered, and how it is counted. */
class AnswerCountsTest {

    final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    final AnswerCounts counts = new AnswerCounts(this.meters, "v4");

    final MockHttpServletResponse servletResponse = new MockHttpServletResponse();

    static final List<PolicyAnswers.Source> SOURCES = List.of(new PolicyAnswers.Source("retention", "Offers", "2026-01"));

    @AfterEach
    void noRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    PolicyAnswers.Answer leave(PolicyAnswers.Answer answer, String answeredBy) {
        var servletRequest = new MockHttpServletRequest(HttpMethod.POST.name(), "/internal/policy/ask");
        var attributes = new ServletRequestAttributes(servletRequest);
        if (answeredBy != null) {
            attributes.setAttribute(ProviderGate.ANSWERED_BY, answeredBy, RequestAttributes.SCOPE_REQUEST);
        }
        RequestContextHolder.setRequestAttributes(attributes);
        var request = new ServletServerHttpRequest(servletRequest) {
            @Override
            public URI getURI() {
                return URI.create("http://localhost/internal/policy/ask");
            }
        };
        return this.counts.beforeBodyWrite(answer, null, null, null, request, new ServletServerHttpResponse(this.servletResponse));
    }

    double counted(String found, String model) {
        var counter = this.meters.find("nimbus.policy.answers").tags("found", found, "model", model).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void anAnswerOfTheBackupCarriesTheNote() {
        var sent = leave(new PolicyAnswers.Answer("The late payment fee is ₹100.", true, SOURCES), "fallback");
        assertThat(sent.answer()).isEqualTo("The late payment fee is ₹100. " + AnswerCounts.FROM_THE_BACKUP);
        assertThat(this.servletResponse.getHeader("X-Nimbus-Model")).isEqualTo("fallback");
        assertThat(counted("true", "fallback")).isEqualTo(1);
    }

    @Test
    void anEmptyAnswerOfTheBackupIsNotPassedOffAsFound() {
        var sent = leave(new PolicyAnswers.Answer(" " + PolicyAnswers.ADVISERS_ONLY, true, SOURCES), "fallback");
        assertThat(sent.found()).isFalse();
        assertThat(sent.answer()).isEqualTo(AnswerCounts.NO_ANSWER_FROM_THE_BACKUP);
        assertThat(sent.sources()).isEqualTo(SOURCES);
        assertThat(counted("false", "fallback")).isEqualTo(1);
        assertThat(counted("true", "fallback")).isZero();
    }

    @Test
    void anAnswerOfTheUsualModelIsLeftAsItIs() {
        var answer = new PolicyAnswers.Answer("The late payment fee is ₹100.", true, SOURCES);
        assertThat(leave(answer, "primary")).isSameAs(answer);
        assertThat(this.servletResponse.getHeader("X-Nimbus-Prompt")).isEqualTo("v4");
    }

    @Test
    void anAnswerWithoutAModelIsCountedAsNone() {
        var answer = new PolicyAnswers.Answer("I cannot find that.", false, List.of());
        assertThat(leave(answer, null)).isSameAs(answer);
        assertThat(counted("false", "none")).isEqualTo(1);
    }

    @Test
    void anEmptyAnswerOfTheUsualModelIsNotCalledTheBackups() {
        var empty = new PolicyAnswers.Answer(" " + PolicyAnswers.ADVISERS_ONLY, true, SOURCES);
        assertThat(leave(empty, "primary")).isSameAs(empty);
        assertThat(counted("true", "primary")).isEqualTo(1);
    }
}
