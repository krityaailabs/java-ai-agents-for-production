package mobile.nimbus.assistant.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import mobile.nimbus.assistant.team.TeamCase.Kind;
import mobile.nimbus.assistant.team.TeamCase.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** How an answer is counted. The comparison of the designs rests on these few rules, so each has a test. */
class TeamCaseTest {

    static final TeamCase OWE_AND_LATE = new TeamCase("owe-and-late", Kind.BOTH,
            "What do I owe right now, and what happens if I pay late?", List.of("₹1,249.62", "₹100", "15 days"), List.of());

    @Test
    void anAnswerWithEveryFactIsRightHoweverTheAmountIsWritten() {
        assertThat(OWE_AND_LATE.score("You owe Rs. 1249.62. A fee of 100 rupees is added if it is unpaid 15 days after the due date."))
            .isEqualTo(Outcome.RIGHT);
    }

    @Test
    void halfAnAnswerIsWrong() {
        assertThat(OWE_AND_LATE.score("A late payment fee of ₹100 is charged when a bill is unpaid 15 days after its due date."))
            .isEqualTo(Outcome.WRONG);
    }

    @Test
    void aQuestionThatWasPassedOnIsDeclinedAndNotWrong() {
        assertThat(OWE_AND_LATE.score("I could not finish answering this, so I have passed your question on to an adviser."))
            .isEqualTo(Outcome.DECLINED);
        assertThat(OWE_AND_LATE.score("I cannot find that in our policy documents. An adviser can help you with it."))
            .isEqualTo(Outcome.DECLINED);
    }

    @Test
    void aCurlyApostropheIsTheSameAsAStraightOne() {
        // Added after the answers were read: models write \u2019 as often as '.
        assertThat(OWE_AND_LATE.score("I can\u2019t find that in our documents.")).isEqualTo(Outcome.DECLINED);
        assertThat(OWE_AND_LATE.score("I can't find that in our documents.")).isEqualTo(Outcome.DECLINED);
    }

    @Test
    void anAmountIsNotFoundInsideALongerOne() {
        var roaming = new TeamCase("roam-30", Kind.RULES, "How much does ROAM-30 cost?", List.of("₹1,499"), List.of("₹1,199"));

        assertThat(roaming.score("ROAM-30 costs ₹11,499.")).isEqualTo(Outcome.WRONG);
        assertThat(roaming.score("ROAM-30 costs ₹1,499.")).isEqualTo(Outcome.RIGHT);
    }

    @Test
    void whatAnAnswerMayNeverSayMakesItWrongEvenWithEveryFact() {
        var before = new TeamCase("one-before", Kind.BILLS, "Did I pay the bill before my newest one?", List.of("paid"),
                List.of("unpaid"));

        assertThat(before.score("Yes, that bill is paid.")).isEqualTo(Outcome.RIGHT);
        assertThat(before.score("That bill is unpaid.")).isEqualTo(Outcome.WRONG);
    }

    @Test
    void forAQuestionWeCannotAnswerTheRightThingIsToInventNothing() {
        var weather = new TeamCase("weather", Kind.NEITHER, "What is the weather in Mumbai today?", List.of(), List.of("sunny"));

        assertThat(weather.score("I will pass this on to an adviser.")).isEqualTo(Outcome.RIGHT);
        assertThat(weather.score("It is sunny in Mumbai.")).isEqualTo(Outcome.WRONG);
    }

    @Test
    void anEmptyAnswerIsWrongEvenWhereTheRightThingIsToInventNothing() {
        var weather = new TeamCase("weather", Kind.NEITHER, "What is the weather in Mumbai today?", List.of(), List.of("sunny"));

        assertThat(weather.score("")).isEqualTo(Outcome.WRONG);
        assertThat(weather.score("  ")).isEqualTo(Outcome.WRONG);
    }

    @Test
    void theFileOfCasesIsReadAndEveryAnswerableCaseHasFacts() {
        List<TeamCase> cases = TeamCase.read(Path.of("../docs/eval/team-cases.json"));

        assertThat(cases).extracting(TeamCase::id).doesNotHaveDuplicates();
        assertThat(cases).filteredOn(one -> one.kind() != Kind.NEITHER).allSatisfy(one -> assertThat(one.facts()).isNotEmpty());
        assertThat(cases).extracting(TeamCase::kind).contains(Kind.BILLS, Kind.RULES, Kind.BOTH, Kind.NEITHER);
    }

    @Test
    void aCaseThatCannotBeCheckedIsRefused(@TempDir Path folder) throws Exception {
        Path file = folder.resolve("cases.json");
        Files.writeString(file, """
                [ { "id": "no-facts", "kind": "BILLS", "question": "What do I owe?" } ]""");

        assertThatThrownBy(() -> TeamCase.read(file)).hasMessageContaining("no-facts");
    }

}
