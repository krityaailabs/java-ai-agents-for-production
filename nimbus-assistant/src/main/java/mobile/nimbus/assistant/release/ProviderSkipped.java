package mobile.nimbus.assistant.release;

import java.time.Duration;

/**
 * Thrown instead of calling the provider while it is left alone after a failure, for a call of a
 * feature that has no other model. The caller learns at once what a timeout would have told it
 * ten seconds later.
 */
public class ProviderSkipped extends RuntimeException {

    private final Duration remaining;

    public ProviderSkipped(Duration remaining) {
        super("The provider failed a moment ago and is left alone for another " + remaining.toSeconds() + " s");
        this.remaining = remaining;
    }

    /** How long until the provider is asked again. */
    public Duration remaining() {
        return this.remaining;
    }
}
