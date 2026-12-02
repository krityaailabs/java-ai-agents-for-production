package mobile.nimbus.assistant.release;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.openai.core.http.Headers;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.UnexpectedStatusCodeException;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

/** A model and a clock for the tests of this package. */
final class TestModels {

    private TestModels() {
    }

    /** A model that answers with a fixed text, or fails as it is told, and keeps what it was sent. */
    static final class Model implements ChatModel {

        final String answer;

        Supplier<RuntimeException> failure;

        final List<Prompt> received = new ArrayList<>();

        Model(String answer) {
            this.answer = answer;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            this.received.add(prompt);
            if (this.failure != null) {
                throw this.failure.get();
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage(this.answer))));
        }
    }

    /** A clock that a test moves on by hand. */
    static final class HandClock extends Clock {

        Instant now = Instant.parse("2026-12-02T10:00:00Z");

        @Override
        public Instant instant() {
            return this.now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** What the client of the provider throws when the provider answers with this status. */
    static RuntimeException status(int status) {
        return UnexpectedStatusCodeException.builder().statusCode(status).headers(Headers.builder().build()).build();
    }

    /** What the client of the provider throws when the provider cannot be reached. */
    static RuntimeException unreachable() {
        return new RuntimeException("the call failed", new OpenAIIoException("Request failed", new java.net.ConnectException()));
    }
}
