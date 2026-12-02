package mobile.nimbus.assistant.release;

import java.time.Duration;

/**
 * The provider is down and the backup model failed too. It is a kind of {@link ProviderSkipped},
 * so the customer and the adviser get the same honest 503 with a time to try again, not an error
 * page. The failure of the backup model is kept as the cause, for the log.
 */
public class BackupDown extends ProviderSkipped {

    public BackupDown(Duration retryAfter, Throwable cause) {
        super(retryAfter);
        initCause(cause);
    }
}
