package mobile.nimbus.integration.letters;

import java.net.ConnectException;
import java.time.Duration;
import java.util.List;

import org.apache.camel.Exchange;
import org.apache.camel.Route;
import org.apache.camel.throttling.ThrottlingExceptionRoutePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lecture 17.5's breaker, in Camel's own terms: when letters keep failing because the agent's
 * service cannot be reached or says it is busy (503, 429), the route stops reading the inbox for a while, and the letters wait
 * there instead of going one by one to .failed. After that while it reads one letter. Camel's policy
 * then goes on reading only when the last failure is older than a minute, the window it counts failures in:
 * with a shorter stop the route stops a second time, also when that one letter was sorted. It lives in this instance's memory, as 17.5's breaker does.
 */
final class StopReading extends ThrottlingExceptionRoutePolicy {

    private static final Logger log = LoggerFactory.getLogger(StopReading.class);

    /** @param failures letters in a minute that could not get an answer from the service; @param openFor how long the route then stops reading */
    StopReading(int failures, Duration openFor) {
        super(failures, 60_000, openFor.toMillis(), List.of(ConnectException.class));
    }

    @Override
    public void onExchangeDone(Route route, Exchange exchange) {
        String before = getStateAsString();
        Exception failure = exchange.getException();
        // The policy counts only the exceptions it was given. "Busy" and "too many requests" are no answer to us either,
        // so for the count they are a connection that failed. The letter's own exception is put back after it.
        boolean asked = failure != null && NotStarted.test(failure);
        if (asked) {
            exchange.setException(new ConnectException(failure.getMessage()));
        }
        try {
            super.onExchangeDone(route, exchange);
        }
        finally {
            if (asked) {
                exchange.setException(failure);
            }
        }
        String after = getStateAsString();
        if (!before.equals(after)) {
            log.warn("LETTERS {}: the route's reading goes from {} to {}",
                    failure == null ? "a letter was sorted" : "a letter failed (" + failure.getClass().getSimpleName() + ")", before, after);
        }
    }
}
