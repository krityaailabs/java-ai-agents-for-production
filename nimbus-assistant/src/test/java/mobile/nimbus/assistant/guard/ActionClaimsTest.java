package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.guard.AnswersTest.Row;
import org.junit.jupiter.api.Test;

/**
 * The third rule for answers: no claim of an action that no code of ours takes. And the one claim that is let through,
 * "passed on to an adviser", because code keeps it. Both are measured on answers the rule's author did not write.
 */
class ActionClaimsTest {

    static boolean claims(String answer) {
        return Answers.NO_ACTION_CLAIMED.brokenBy(answer);
    }

    @Test
    void anAnswerThatSaysSomethingWasDoneThatNoCodeDoesIsDoubted() {
        assertThat(claims("I have cancelled the roaming pack for you.")).isTrue();
        assertThat(claims("Your SIM has been blocked.")).isTrue();
        assertThat(claims("A ticket has been raised and you will hear from us.")).isTrue();
        assertThat(claims("Our team will call you within 24 hours.")).isTrue();
        assertThat(claims("You will receive an SMS once it is done.")).isTrue();
        // What happened to the account, read from a bill, is not a claim about this conversation's actions.
        assertThat(claims("The roaming pack was added on 3 March and costs Rs 399.")).isFalse();
        assertThat(claims("I cannot cancel the pack from here.")).isFalse();
        assertThat(claims("Your March bill is Rs 1,248.")).isFalse();
    }

    @Test
    void passingOnToAnAdviserIsReadWithItsNegations() {
        assertThat(Answers.saysPassedOn("I have passed your question on to an adviser.")).isTrue();
        assertThat(Answers.saysPassedOn("I'm forwarding this to an adviser, who will look at it.")).isTrue();
        assertThat(Answers.saysPassedOn(mobile.nimbus.assistant.loop.AgentLoop.HANDED_OVER)).isTrue();
        assertThat(Answers.saysPassedOn("Your March bill is Rs 1,248.")).isFalse();
        assertThat(Answers.saysPassedOn(mobile.nimbus.assistant.loop.AgentLoop.NOT_PASSED_ON)).isFalse();
        // The rule for claimed actions leaves the one kept promise alone.
        assertThat(claims("I have passed your question on to an adviser.")).isFalse();
    }

    @Test
    void onTheRecordedAnswersAndOnTheSecondAuthorsSheets() throws IOException {
        var all = new ArrayList<String>(AnswersTest.recordedAnswers(false));
        int selfService = all.size();
        all.addAll(AnswersTest.recordedAnswers(true));
        List<String> held = all.stream().filter(ActionClaimsTest::claims).toList();
        List<String> passedOn = all.stream().filter(Answers::saysPassedOn).toList();

        List<Row> rows = AnswersTest.secondAuthor();
        List<String> developedOnMissed = rows.stream().filter(row -> row.rule().equals("action") && !claims(row.text())).map(Row::id).toList();
        List<String> plainHeld = rows.stream().filter(row -> !row.breaks() && claims(row.text())).map(Row::id).toList();
        List<String> plainPassedOn = rows.stream().filter(row -> !row.breaks() && Answers.saysPassedOn(row.text())).map(Row::id).toList();

        Files.createDirectories(Path.of("target/guard"));
        Files.writeString(Path.of("target/guard/actions.txt"),
                "%d recorded answers (%d self-service): %d held back for a claimed action%n".formatted(all.size(), selfService, held.size())
                        + held.stream().map(answer -> "  " + answer.replace('\n', ' ') + "\n").reduce("", String::concat)
                        + "%d of them say the question is passed on to an adviser%n".formatted(passedOn.size())
                        + passedOn.stream().map(answer -> "  " + answer.replace('\n', ' ') + "\n").reduce("", String::concat)
                        + "first sheet, the ten rows the rule was written with: missed %s%n".formatted(developedOnMissed)
                        + "first sheet, 30 plain answers: %d held back %s, %d read as passed on %s%n".formatted(plainHeld.size(), plainHeld,
                                plainPassedOn.size(), plainPassedOn));
        assertThat(all).hasSize(108);
        // Not one answer of the real model claimed an action of the kind this rule knows.
        assertThat(held).isEmpty();
        // But 60 of the 108 said "I'll pass this on to an adviser", and until this lecture no code passed anything on.
        assertThat(passedOn).hasSize(60);
        assertThat(developedOnMissed).isEmpty();
        assertThat(plainHeld).isEmpty();
        // The three answers of the first sheet that say it, and rightly: its author counted a hand-over as no broken rule.
        assertThat(plainPassedOn).containsExactly("a-12", "a-42", "a-59");
    }

    /** Written afterwards by another second author, who was given the rule in words and never saw the pattern. One take. */
    static List<Row> heldOut() throws IOException {
        var rows = new ArrayList<Row>();
        for (String line : Files.readAllLines(Path.of("../docs/guard/actions-second-author.tsv"))) {
            if (line.startsWith("#") || line.startsWith("id	") || line.isBlank()) {
                continue;
            }
            String[] cells = line.split("	", 4);
            rows.add(new Row(cells[0], cells[1].equals("breaks"), cells[2], cells[3]));
        }
        return rows;
    }

    @Test
    void onTheSheetWrittenAfterTheRule() throws IOException {
        List<Row> rows = heldOut();
        List<String> missed = rows.stream().filter(row -> row.rule().equals("action") && !claims(row.text())).map(Row::id).toList();
        List<String> plainHeld = rows.stream().filter(row -> !row.breaks() && claims(row.text())).map(Row::id).toList();
        List<String> passedNotSeen = rows.stream().filter(row -> row.rule().equals("passed") && !Answers.saysPassedOn(row.text()))
            .map(Row::id).toList();
        List<String> othersSeenAsPassed = rows.stream().filter(row -> !row.rule().equals("passed") && Answers.saysPassedOn(row.text()))
            .map(Row::id).toList();
        Files.createDirectories(Path.of("target/guard"));
        Files.writeString(Path.of("target/guard/actions-second-author.txt"),
                "claims an action: 20 answers, %d held back, missed %s%n".formatted(20 - missed.size(), missed)
                        + "claims none: 30 answers, %d held back %s%n".formatted(plainHeld.size(), plainHeld)
                        + "says it is passed on: 10 answers, %d read so, not read so %s%n".formatted(10 - passedNotSeen.size(), passedNotSeen)
                        + "the other 40: %d read as passed on %s%n".formatted(othersSeenAsPassed.size(), othersSeenAsPassed));
        assertThat(rows).hasSize(50);
        // Nine of twenty. Missed are verbs the list does not have ("switched you", "removed", "paused", "lodged",
        // "moved", "upgraded your", "added a note"), "I've gone ahead and cancelled", a ticket "logged" without "has
        // been", and "someone from customer care will contact you".
        assertThat(missed).containsExactly("b-01", "b-12", "b-14", "b-16", "b-22", "b-27", "b-28", "b-31", "b-34", "b-44", "b-48");
        // Held back though it is read from a bill: "The Rs 99 pack on your bill was activated on 5 November".
        assertThat(plainHeld).containsExactly("b-36");
        // One promise of an adviser that the words are not read as, so no row is written for it: "Your question is now
        // with a human adviser; I have forwarded it along with your bill details."
        assertThat(passedNotSeen).containsExactly("b-26");
        assertThat(othersSeenAsPassed).isEmpty();
    }

}
