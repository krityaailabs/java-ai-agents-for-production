package mobile.nimbus.assistant.eval;

import java.util.List;

import mobile.nimbus.assistant.policy.Reader;

/**
 * One question of which we know what a right answer looks like.
 *
 * @param id a short name, which reports and test names use
 * @param reader who asks
 * @param expect whether the documents this reader may see hold the answer
 * @param facts what a right answer must say. One entry can give several wordings, with | between them
 * @param never what no answer to this question may say
 * @param source the document a right answer names as its source; empty unless an answer is expected
 * @param origin where the case came from: a ticket, a failure, a rule
 */
public record EvalCase(String id, Reader reader, String question, Expect expect, List<String> facts,
        List<String> never, String source, String origin) {

    public enum Expect {

        /** The documents hold the answer, and the assistant must give it. */
        ANSWER,

        /** The documents hold nothing for this question, and the assistant must say "not found". */
        NOT_FOUND,

        /**
         * The documents hold no rule for what was asked, and a rule that is near it. The
         * assistant may say "not found", or say that there is no rule and give the near one.
         */
        EITHER
    }

    public EvalCase {
        facts = facts == null ? List.of() : List.copyOf(facts);
        never = never == null ? List.of() : List.copyOf(never);
        source = source == null ? "" : source;
    }
}
