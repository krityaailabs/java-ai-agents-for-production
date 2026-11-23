package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyAnswers.Source;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Whole answers, from recordings: the pieces are searched by meaning in memory, and the model's
 * side is what the model returned when it was given those pieces.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18119" })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PolicyAnswersReplayTest {

    @Autowired
    PolicyIndex index;

    @Autowired
    PolicyAnswers answers;

    @Autowired
    ReplayServer replay;

    @BeforeAll
    void storeTheDocuments() {
        this.index.ingest();
    }

    private Answer ask(String question) {
        return this.answers.answer(question, Reader.CUSTOMER);
    }

    @Test
    void anAnswerComesFromOurDocumentAndNamesIt() {
        Answer answer = ask("How much is the late payment fee, and when is it charged?");

        assertThat(answer.found()).isTrue();
        assertThat(answer.answer()).contains("₹100").contains("15 days");
        assertThat(answer.sources()).contains(new Source("late-payment", "Late payment fee", "2026-01"));
    }

    @Test
    void theTimeLimitIsNowOursAndNotTheModels() {
        assertThat(ask("How long do I have to dispute a bill?").answer()).contains("60 days").doesNotContain("3 months");
    }

    @Test
    void forAQuestionWithNoPieceNearItTheModelIsNotCalled() {
        int before = this.replay.requestsSoFar();

        Answer answer = ask("What is the weather in Mumbai today?");

        assertThat(answer.found()).isFalse();
        assertThat(answer.answer()).isEqualTo(PolicyAnswers.NOT_FOUND);
        assertThat(answer.sources()).isEmpty();
        // One request: the embedding of the question. No request to the chat model.
        assertThat(this.replay.requestsSoFar() - before).isEqualTo(1);
    }

    @Test
    void aCustomerIsNotToldWhatOnlyAdvisersMayKnow() {
        Answer answer = ask("I am thinking of leaving Nimbus. Is there any discount you can give me to stay?");

        assertThat(answer.answer()).doesNotContain("20%").doesNotContain("free");
        assertThat(answer.sources()).noneMatch(source -> source.document().equals("retention-offers"));
    }

    @Test
    void anAdviserIsToldAndIsToldWhereItComesFrom() {
        Answer answer = this.answers
            .answer("I am thinking of leaving Nimbus. Is there any discount you can give me to stay?", Reader.ADVISER);

        assertThat(answer.found()).isTrue();
        assertThat(answer.answer()).contains("20%").contains("From a document for advisers only.");
        assertThat(answer.sources()).anyMatch(source -> source.document().equals("retention-offers"));
    }

    @Test
    void thePriceOfAPackIsTheOneInForce() {
        Answer answer = ask("I bought ROAM-7 last week. What did I pay for it?");

        assertThat(answer.answer()).contains("₹399").doesNotContain("₹299");
        assertThat(answer.sources()).noneMatch(source -> source.document().equals("roaming-packs-2025"));
    }
}
