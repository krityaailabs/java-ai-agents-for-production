package mobile.nimbus.assistant.policy;

import java.util.List;

/**
 * Who a search is for. It is decided by the endpoint a question came in through, never by
 * anything in the question or in the request body: a caller must not be able to choose it.
 */
public enum Reader {

    /** The customer channel: documents that anybody may read. */
    CUSTOMER(List.of("PUBLIC")),

    /** An adviser in the call centre: also the documents written for advisers only. */
    ADVISER(List.of("PUBLIC", "INTERNAL"));

    private final List<String> audiences;

    Reader(List<String> audiences) {
        this.audiences = audiences;
    }

    /** The values of a document's "audience" line that this reader may be shown. */
    public List<String> mayRead() {
        return this.audiences;
    }
}
