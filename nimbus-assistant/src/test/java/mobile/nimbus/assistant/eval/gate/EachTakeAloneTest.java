package mobile.nimbus.assistant.eval.gate;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * How most test suites meet a model: one test for a case, one answer for a test. This class is
 * not part of the build. It is here to show what happens to such a test when the build is told
 * to run failing tests again:
 *
 * <pre>./mvnw -pl nimbus-assistant test -Dtest=EachTakeAloneTest -Dnimbus.eval.each-take-alone=true
 *     -Dsurefire.rerunFailingTestsCount=2</pre>
 *
 * It asks no model. The baseline holds what three recorded answers to every case scored, and
 * each time a case is tested it gets the next of the three, as a new call to the model would
 * give it a new answer.
 */
@EnabledIfSystemProperty(named = "nimbus.eval.each-take-alone", matches = "true")
class EachTakeAloneTest {

    static final Scores BASELINE = Scores.read(Path.of("../docs/eval/baseline.tsv"));

    /** How often each case has been tested in this JVM. A test that is run again asks again. */
    static final Map<String, AtomicInteger> ASKED = new ConcurrentHashMap<>();

    static Stream<String> cases() {
        return BASELINE.cases().keySet().stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void oneAnswerToTheCasePasses(String id) {
        int answer = ASKED.computeIfAbsent(id, key -> new AtomicInteger()).getAndIncrement() % BASELINE.takes();

        assertThat(BASELINE.cases().get(id).get(answer)).as("%s, answer %d of %d", id, answer + 1, BASELINE.takes())
            .isEqualTo(Scores.OK);
    }
}
