package mobile.nimbus.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import mobile.nimbus.assistant.eval.EvalCase.Expect;
import mobile.nimbus.assistant.policy.PolicyDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvalCasesTest {

    private static final Path CASES = Path.of("../docs/eval/policy-cases.json");

    @TempDir
    Path folder;

    private Path file(String json) throws IOException {
        return Files.writeString(this.folder.resolve("cases.json"), json);
    }

    @Test
    void theFileOfCasesIsReadAndCoversMoreThanTheQuestionsWithAnAnswer() {
        List<EvalCase> cases = EvalCases.read(CASES);

        assertThat(cases).hasSizeGreaterThanOrEqualTo(40);
        // A set with only answerable questions cannot notice an assistant that answers everything.
        assertThat(cases).filteredOn(one -> one.expect() != Expect.ANSWER).hasSizeGreaterThanOrEqualTo(10);
    }

    @Test
    void everySourceThatACaseNamesIsADocumentWeHave() {
        List<String> documents = PolicyDocument.readAll(Path.of("../docs/policies")).stream().map(PolicyDocument::id).toList();

        for (EvalCase one : EvalCases.read(CASES)) {
            if (one.expect() == Expect.ANSWER) {
                assertThat(documents).as(one.id()).containsAnyElementsOf(List.of(one.source().split("\\|")));
            }
        }
    }

    @Test
    void aCaseThatCannotBeCheckedIsRefusedWithEveryProblemNamed() throws IOException {
        Path bad = file("""
                [ { "id": "one", "reader": "CUSTOMER", "question": "A question?", "expect": "ANSWER", "origin": "a test" },
                  { "id": "one", "reader": "CUSTOMER", "question": "Another?", "expect": "NOT_FOUND", "facts": ["x"], "origin": "a test" },
                  { "id": "two", "reader": "CUSTOMER", "question": "A third?", "expect": "NOT_FOUND" } ]
                """);

        assertThatThrownBy(() -> EvalCases.read(bad))
            .hasMessageContaining("one: a case that expects an answer needs at least one fact and a source")
            .hasMessageContaining("one: the id is used twice")
            .hasMessageContaining("one: only a case that expects an answer can have facts or a source")
            .hasMessageContaining("two: a case needs an origin");
    }

    @Test
    void anEmptyFileIsRefusedBecauseARunOverNoCasesWouldPass() throws IOException {
        assertThatThrownBy(() -> EvalCases.read(file("[]"))).hasMessageContaining("the file holds no cases");
    }
}
