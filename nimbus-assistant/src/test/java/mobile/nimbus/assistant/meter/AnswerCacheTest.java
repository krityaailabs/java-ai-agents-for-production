package mobile.nimbus.assistant.meter;

import mobile.nimbus.assistant.policy.PolicyAnswers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import mobile.nimbus.assistant.policy.PolicyAnswers.Answer;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AnswerCacheTest {

    static final String QUESTION = "How much does it cost to pause my plan?";

    static final String INSTRUCTIONS = "Answer only from the extracts.";

    SimpleMeterRegistry meters = new SimpleMeterRegistry();

    AnswerCache cache = new AnswerCache(this.meters, true, 100, Duration.ofHours(24), Duration.ofSeconds(5));

    AtomicInteger modelCalls = new AtomicInteger();

    ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        this.threads.shutdownNow();
    }

    static Hit piece(String text, String version, String audience) {
        return new Hit("fees-3", 0.9, "fees.md", "Pausing a plan", "Pausing a plan", version, audience, text);
    }

    static final List<Hit> PIECES = List.of(piece("A plan can be paused for up to 90 days for 99 rupees.", "2026-09", "PUBLIC"));

    Answer model() {
        this.modelCalls.incrementAndGet();
        return new Answer("It costs ₹99.", true, List.of());
    }

    Answer ask(String question, Reader reader, String instructions, List<Hit> pieces) {
        return this.cache.answer(question, reader, instructions, pieces, this::model);
    }

    Answer ask() {
        return ask(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES);
    }

    double count(String result) {
        return this.meters.find("nimbus.answers.cache").tag("result", result).counter().count();
    }

    /** A model call that holds on until it is released, and says when it has begun. */
    record Held(CountDownLatch inside, CountDownLatch release, Supplier<Answer> call) {
    }

    Held held(RuntimeException failure) {
        var inside = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        return new Held(inside, release, () -> {
            this.modelCalls.incrementAndGet();
            inside.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (failure != null) {
                throw failure;
            }
            return new Answer("It costs ₹99.", true, List.of());
        });
    }

    @Test
    void anAnswerThatFoundNothingIsNotKeptSoTheNextAskerGetsAnotherTry() {
        Supplier<Answer> unlucky = () -> {
            this.modelCalls.incrementAndGet();
            return new Answer("I cannot find that in our documents.", false, List.of());
        };
        this.cache.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, unlucky);

        Answer second = ask();

        assertThat(this.modelCalls).hasValue(2);
        assertThat(second.found()).isTrue();
        assertThat(count("miss")).isEqualTo(2);
    }

    @Test
    void theSameQuestionOnTheSamePiecesIsPaidForOnce() {
        ask();
        ask("how much does it cost to pause my plan", Reader.CUSTOMER, INSTRUCTIONS, PIECES);

        assertThat(this.modelCalls).hasValue(1);
        assertThat(count("hit")).isEqualTo(1);
        assertThat(count("miss")).isEqualTo(1);
    }

    @Test
    void aChangedDocumentIsANewAnswerWithoutAnybodyClearingTheCache() {
        ask();
        ask(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, List.of(piece("A plan can be paused for up to 60 days for 149 rupees.", "2026-12", "PUBLIC")));

        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void aPieceThatIsNowForAdvisersOnlyIsANewAnswerToo() {
        ask();
        ask(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, List.of(piece("A plan can be paused for up to 90 days for 99 rupees.", "2026-09", "INTERNAL")));

        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void changedInstructionsUnderTheSameVersionAreANewAnswer() {
        ask();
        ask(QUESTION, Reader.CUSTOMER, INSTRUCTIONS + " Name the source.", PIECES);

        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void anAdviserIsNeverGivenACustomersAnswerNorTheOtherWayRound() {
        ask();
        ask(QUESTION, Reader.ADVISER, INSTRUCTIONS, PIECES);

        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void anotherWordingIsAnotherQuestion() {
        ask();
        ask("What is the fee for pausing my plan?", Reader.CUSTOMER, INSTRUCTIONS, PIECES);

        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void anAnswerThatFailedIsNotKept() {
        assertThatThrownBy(() -> this.cache.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, () -> {
            throw new IllegalStateException("the provider did not answer");
        })).isInstanceOf(IllegalStateException.class);

        ask();

        assertThat(this.modelCalls).hasValue(1);
    }

    @Test
    void aSecondRequestThatComesWhileTheFirstIsAskingWaitsForItsAnswer() throws Exception {
        Held first = held(null);
        Future<Answer> one = this.threads.submit(() -> this.cache.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, first.call()));
        assertThat(first.inside().await(5, TimeUnit.SECONDS)).isTrue();
        Future<Answer> two = this.threads.submit(() -> ask());
        // Released only once the second request is waiting, so it cannot find a kept answer instead.
        await().atMost(Duration.ofSeconds(5)).until(() -> this.cache.waiting() == 1);
        first.release().countDown();

        assertThat(one.get(5, TimeUnit.SECONDS).answer()).isEqualTo("It costs ₹99.");
        assertThat(two.get(5, TimeUnit.SECONDS).answer()).isEqualTo("It costs ₹99.");
        assertThat(this.modelCalls).hasValue(1);
        assertThat(count("hit")).isEqualTo(1);
    }

    @Test
    void aWaitingRequestGetsTheFailureAsItWasThrownAndNoHitIsCounted() throws Exception {
        Held first = held(new IllegalStateException("the provider did not answer"));
        Future<Answer> one = this.threads.submit(() -> this.cache.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, first.call()));
        assertThat(first.inside().await(5, TimeUnit.SECONDS)).isTrue();
        Future<Throwable> two = this.threads.submit(() -> {
            try {
                ask();
                return null;
            }
            catch (RuntimeException failed) {
                return failed;
            }
        });
        await().atMost(Duration.ofSeconds(5)).until(() -> this.cache.waiting() == 1);
        first.release().countDown();

        assertThat(two.get(5, TimeUnit.SECONDS)).isInstanceOf(IllegalStateException.class).hasMessage("the provider did not answer");
        assertThat(count("hit")).isZero();
        assertThatThrownBy(() -> one.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void aWaitingRequestWhoseAnswerIsLateAsksTheModelItself() throws Exception {
        var impatient = new AnswerCache(new SimpleMeterRegistry(), true, 100, Duration.ofHours(24), Duration.ofMillis(100));
        Held first = held(null);
        Future<Answer> one = this.threads.submit(() -> impatient.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, first.call()));
        assertThat(first.inside().await(5, TimeUnit.SECONDS)).isTrue();

        Answer two = impatient.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, this::model);
        first.release().countDown();

        assertThat(two.answer()).isEqualTo("It costs ₹99.");
        assertThat(one.get(5, TimeUnit.SECONDS).answer()).isEqualTo("It costs ₹99.");
        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void switchedOffItAsksTheModelEveryTime() {
        var off = new AnswerCache(new SimpleMeterRegistry(), false, 100, Duration.ofHours(24), Duration.ofSeconds(5));
        for (int i = 0; i < 2; i++) {
            off.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, this::model);
        }

        assertThat(this.modelCalls).hasValue(2);
    }

    /** The first request was cancelled: that is its own end, not an answer about the question. */
    @Test
    void aWaitingRequestAsksItselfWhenTheOtherOneWasCancelled() throws Exception {
        Held first = held(new IllegalStateException("stopped", new InterruptedException()));
        this.threads.submit(() -> this.cache.answer(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, PIECES, first.call()));
        assertThat(first.inside().await(5, TimeUnit.SECONDS)).isTrue();
        Future<Answer> two = this.threads.submit(() -> ask());
        await().atMost(Duration.ofSeconds(5)).until(() -> this.cache.waiting() == 1);
        first.release().countDown();

        assertThat(two.get(5, TimeUnit.SECONDS).answer()).isEqualTo("It costs ₹99.");
        assertThat(this.modelCalls).hasValue(2);
    }

    @Test
    void textThatLooksLikeTwoPiecesIsNotTheKeyOfTwoPieces() {
        List<Hit> one = List.of(piece("A.\nfees.md|Pausing a plan|Pausing a plan|PUBLIC|2026-09|B.", "2026-09", "PUBLIC"));
        List<Hit> two = List.of(piece("A.", "2026-09", "PUBLIC"), piece("B.", "2026-09", "PUBLIC"));

        assertThat(AnswerCache.key(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, one))
            .isNotEqualTo(AnswerCache.key(QUESTION, Reader.CUSTOMER, INSTRUCTIONS, two));
    }

    @Test
    void nobodyCanChangeTheSourcesOfAKeptAnswer() {
        var sources = new java.util.ArrayList<>(List.of(new PolicyAnswers.Source("fees", "Pausing a plan", "2026-09")));
        var answer = new Answer("It costs ₹99.", true, sources);
        sources.clear();

        assertThat(answer.sources()).hasSize(1);
        assertThatThrownBy(() -> answer.sources().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
