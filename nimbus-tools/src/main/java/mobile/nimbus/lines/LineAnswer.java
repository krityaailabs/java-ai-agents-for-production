package mobile.nimbus.lines;

import java.time.Instant;

/**
 * Everything that asking about a line can end in. The list is closed, and a caller has to say
 * what it does with each entry: the compiler does not build a switch that leaves one out. The
 * old systems have many more ways to fail than four. Which of them is which entry is decided
 * in one place, LegacyLines, and a caller never sees the difference.
 */
public sealed interface LineAnswer {

    /**
     * The systems answered.
     *
     * @param asOf when they did. An answer may be a minute old when it is passed on, and it says so.
     */
    record Known(Line line, Instant asOf) implements LineAnswer {
    }

    /** There is no such customer. Asking again does not change that. */
    record NoSuchCustomer() implements LineAnswer {
    }

    /** The network said that it is busy. That passes: the same question may be answered a minute later. */
    record Busy() implements LineAnswer {
    }

    /** No answer, and no reason to think that asking again soon would get one. Somebody of ours has to look. */
    record Unavailable() implements LineAnswer {
    }

}
