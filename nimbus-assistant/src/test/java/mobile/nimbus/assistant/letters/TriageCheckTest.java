package mobile.nimbus.assistant.letters;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.letters.TriageReply.Team;
import org.junit.jupiter.api.Test;

class TriageCheckTest {

    static final String LETTER = "My October bill is 1,249.62. Is bill 90311 right? Customer number 1042.";

    @Test
    void numbersThatStandInTheLetterAreKept() {
        Triage triage = Triage.checked("L-1", LETTER, new TriageReply(Team.billing, "1042", "90311", "Is my bill right?"));

        assertThat(triage.customerId()).isEqualTo(1042);
        assertThat(triage.billId()).isEqualTo(90311);
        assertThat(triage.dropped()).isEmpty();
    }

    @Test
    void aNumberThatTheLetterDoesNotHaveIsDropped() {
        Triage triage = Triage.checked("L-1", LETTER, new TriageReply(Team.billing, "1077", "", "Is my bill right?"));

        assertThat(triage.customerId()).isNull();
        assertThat(triage.dropped()).containsExactly("customerId 1077: not a number in the letter");
    }

    @Test
    void aPieceOfAnAmountIsNotANumberOfTheLetter() {
        Triage triage = Triage.checked("L-1", LETTER, new TriageReply(Team.billing, "249", "62", ""));

        assertThat(triage.customerId()).isNull();
        assertThat(triage.billId()).isNull();
        assertThat(triage.dropped()).hasSize(2);
    }

    @Test
    void onlyABillingLetterCarriesAQuestion() {
        Triage triage = Triage.checked("L-2", "No signal. Customer 1077.", new TriageReply(Team.network, "1077", "", "Why is there no signal?"));

        assertThat(triage.question()).isEmpty();
        assertThat(triage.dropped()).containsExactly("question: only a billing letter has one");
    }
}
