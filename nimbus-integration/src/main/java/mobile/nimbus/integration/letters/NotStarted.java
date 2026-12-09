package mobile.nimbus.integration.letters;

import java.net.ConnectException;

import org.apache.camel.http.base.HttpOperationFailedException;
import org.springframework.web.client.HttpStatusCodeException;

/**
 * The failures after which asking the agent's service again is safe, and may turn out differently:
 * it could not be reached, or it answered 503 (busy) or 429 (too many requests). Nothing was
 * started for them, so a second request pays for nothing twice. Lecture 17.4's rule: ask again what
 * may turn out differently, never a no. A timeout is not here: the run behind it may still be going.
 */
public final class NotStarted {

    private NotStarted() {
    }

    public static boolean test(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof ConnectException) {
                return true;
            }
            if (t instanceof HttpOperationFailedException http && busy(http.getStatusCode())) {
                return true;
            }
            if (t instanceof HttpStatusCodeException http && busy(http.getStatusCode().value())) {
                return true;
            }
        }
        return false;
    }

    private static boolean busy(int status) {
        return status == 503 || status == 429;
    }
}
