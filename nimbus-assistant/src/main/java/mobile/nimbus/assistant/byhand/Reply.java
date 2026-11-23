package mobile.nimbus.assistant.byhand;

/**
 * Everything a model call can come back as. Sealed: these four and no others, and the compiler
 * knows it.
 */
public sealed interface Reply permits Reply.Answer, Reply.CutOff, Reply.Refused, Reply.Failed {

    /** The model finished and wrote something. */
    record Answer(String text, long inputTokens, long outputTokens) implements Reply {
    }

    /** The model stopped before it finished. The tokens were spent all the same. */
    record CutOff(String reason, long outputTokens) implements Reply {
    }

    /** The model declined, in its own words. */
    record Refused(String why) implements Reply {
    }

    /** No usable answer. Status is the provider's HTTP status, or 0 when no answer arrived at all. */
    record Failed(int status, String message) implements Reply {
    }
}
