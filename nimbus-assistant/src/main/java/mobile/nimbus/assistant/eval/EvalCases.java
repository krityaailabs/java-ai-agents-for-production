package mobile.nimbus.assistant.eval;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import mobile.nimbus.assistant.eval.EvalCase.Expect;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads the file of cases, and refuses a file with a case that cannot be checked. */
public final class EvalCases {

    private EvalCases() {
    }

    public static List<EvalCase> read(Path file) {
        List<EvalCase> cases = JsonMapper.builder().build().readValue(file.toFile(), new TypeReference<List<EvalCase>>() {
        });
        var problems = new ArrayList<String>();
        var ids = new HashSet<String>();
        for (EvalCase one : cases) {
            String id = one.id() == null || one.id().isBlank() ? "(a case without an id)" : one.id();
            if (!ids.add(id)) {
                problems.add(id + ": the id is used twice");
            }
            if (one.reader() == null || one.question() == null || one.question().isBlank()) {
                problems.add(id + ": a case needs a reader and a question");
            }
            if (one.origin() == null || one.origin().isBlank()) {
                problems.add(id + ": a case needs an origin, so that the next person knows why it is here");
            }
            if (one.expect() == null) {
                problems.add(id + ": a case needs to say what is expected");
            }
            if (one.expect() == Expect.ANSWER && (one.facts().isEmpty() || one.source().isEmpty())) {
                problems.add(id + ": a case that expects an answer needs at least one fact and a source");
            }
            if (one.expect() != Expect.ANSWER && (!one.facts().isEmpty() || !one.source().isEmpty())) {
                problems.add(id + ": only a case that expects an answer can have facts or a source");
            }
        }
        if (cases.isEmpty()) {
            problems.add("the file holds no cases");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException(file + ":\n  " + String.join("\n  ", problems));
        }
        return cases;
    }
}
