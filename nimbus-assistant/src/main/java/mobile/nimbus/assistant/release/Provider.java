package mobile.nimbus.assistant.release;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIRetryableException;
import com.openai.errors.OpenAIServiceException;

/**
 * What this service knows about the model provider: whether it failed a moment ago. Every part
 * that has another way to answer asks here first, so that after one failure no customer waits
 * for a timeout that is already known. After a while the provider is asked again.
 */
public class Provider {

    private final Clock clock;

    private final Duration skipFor;

    /** Until this moment, in milliseconds since the epoch, the provider is not asked. */
    private final AtomicLong skipUntil = new AtomicLong();

    public Provider(Clock clock, Duration skipFor) {
        this.clock = clock;
        this.skipFor = skipFor;
    }

    /** True while the provider is left alone after a failure. */
    public boolean skipped() {
        return !remaining().isZero();
    }

    /** The provider just failed: leave it alone for a while. */
    public void failed() {
        this.skipUntil.set(this.clock.millis() + this.skipFor.toMillis());
    }

    public Duration skipFor() {
        return this.skipFor;
    }

    /** Forget the last failure. For tests that share one service. */
    void forget() {
        this.skipUntil.set(0);
    }

    /** How long the provider is still left alone; zero when it is not. */
    public Duration remaining() {
        long left = this.skipUntil.get() - this.clock.millis();
        // More than the whole window can only mean that the machine's clock was set back. Then the provider
        // is asked again, and is not left alone for as long as the clock was wrong.
        return left <= 0 || left > this.skipFor.toMillis() ? Duration.ZERO : Duration.ofMillis(left);
    }

    /**
     * True when the provider could not answer: it was not reached or took too long (an I/O
     * failure), it said it was overloaded or broken (408, 429, 5xx), or it would not let us in
     * (401, 403). Everything else is false: a request it called wrong (400, 404, 422), an answer
     * that could not be read, and any failure of our own code. Another way of answering would hide
     * those, so they stay errors. A replay miss is a 404, and stays an error too.
     */
    public static boolean trouble(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof OpenAIServiceException service) {
                int status = service.statusCode();
                return status == 401 || status == 403 || status == 408 || status == 429 || status >= 500;
            }
            if (cause instanceof ProviderSkipped || cause instanceof OpenAIIoException
                    || cause instanceof OpenAIRetryableException || cause instanceof java.io.IOException) {
                return true;
            }
        }
        return false;
    }

    /** The first line of what went wrong, for a log line. */
    public static String firstLine(Throwable ex) {
        String message = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        int end = message.indexOf('\n');
        return (end < 0 ? message : message.substring(0, end)).strip();
    }
}
