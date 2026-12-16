package mobile.nimbus.assistant.release;

import mobile.nimbus.assistant.release.Canary.Counts;
import mobile.nimbus.assistant.release.Canary.Verdict;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class CanaryTest {

    /** Two pods' text, as the shell script puts it into one file: lines of the other channel and other counters are left out. */
    static final String TWO_PODS = """
            # HELP http_server_requests_seconds
            # TYPE http_server_requests_seconds summary
            http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SUCCESS",status="200",uri="/policy/ask"} 40
            http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SERVER_ERROR",status="500",uri="/policy/ask"} 2
            http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SUCCESS",status="200",uri="/internal/policy/ask"} 9
            http_server_requests_seconds_sum{error="none",exception="none",method="POST",outcome="SUCCESS",status="200",uri="/policy/ask"} 3.2
            nimbus_policy_answers_total{found="true",model="primary",path="/policy/ask"} 30.0
            nimbus_policy_answers_total{found="false",model="none",path="/policy/ask"} 6.0
            nimbus_policy_answers_total{found="false",model="primary",path="/policy/ask"} 4.0
            nimbus_policy_answers_total{found="false",model="primary",path="/internal/policy/ask"} 3.0
            http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SUCCESS",status="200",uri="/policy/ask"} 11
            nimbus_policy_answers_total{found="true",model="fallback",path="/policy/ask"} 11.0
            """;

    @Test
    void theCountsOfThePolicyChannelAreAddedUpOverEveryPod() {
        assertThat(Canary.counts(TWO_PODS)).isEqualTo(new Counts(53, 2, 51, 10));
    }

    @Test
    void theZOfTwoSharesIsTheTestForTwoProportions() {
        // 12 of 40 against 6 of 120: pooled 18/160, standard error sqrt(0.1125 * 0.8875 * (1/40 + 1/120)) = 0.05770
        assertThat(Canary.z(12, 40, 6, 120)).isCloseTo((0.30 - 0.05) / 0.057702, within(0.001));
        assertThat(Canary.z(0, 40, 0, 120)).isZero();
        assertThat(Canary.z(3, 0, 6, 120)).isZero();
    }

    @Test
    void withTooFewRequestsNothingIsDecidedEvenWhenItLooksBad() {
        var stable = new Counts(90, 0, 90, 9);
        var canary = new Counts(29, 10, 19, 19);
        assertThat(Canary.judge(stable, canary).verdict()).isEqualTo(Verdict.WAIT);
    }

    @Test
    void aCanaryThatSendsAwayAsManyAsTheStablePodsMayBePromoted() {
        var stable = new Counts(90, 0, 90, 18);
        var canary = new Counts(30, 0, 30, 7);
        assertThat(Canary.judge(stable, canary).verdict()).isEqualTo(Verdict.PROMOTE);
    }

    @Test
    void aCanaryThatSendsAwayClearlyMoreIsRolledBack() {
        var stable = new Counts(90, 0, 90, 9);
        var canary = new Counts(30, 0, 30, 9);
        var result = Canary.judge(stable, canary);
        assertThat(result.sentAway().worse()).isTrue();
        assertThat(result.verdict()).isEqualTo(Verdict.ROLL_BACK);
        assertThat(Canary.text(result)).contains("verdict: ROLL BACK").doesNotContain("%n").contains("\n\nverdict");
    }

    @Test
    void aCanaryWithMoreErrorsIsRolledBackWhateverItAnswers() {
        var stable = new Counts(90, 0, 90, 9);
        var canary = new Counts(30, 4, 26, 2);
        assertThat(Canary.judge(stable, canary).errors().worse()).isTrue();
        assertThat(Canary.judge(stable, canary).verdict()).isEqualTo(Verdict.ROLL_BACK);
    }

    @Test
    void aCanaryThatIsClearlyBetterIsNotRolledBack() {
        var stable = new Counts(90, 3, 87, 30);
        var canary = new Counts(30, 0, 30, 2);
        var result = Canary.judge(stable, canary);
        assertThat(result.sentAway().z()).isLessThan(-Canary.LIMIT);
        assertThat(result.verdict()).isEqualTo(Verdict.PROMOTE);
    }

    @Test
    void withTooFewRequestsToTheStablePodsNothingIsDecided() {
        assertThat(Canary.judge(new Counts(0, 0, 0, 0), new Counts(30, 0, 30, 0)).verdict()).isEqualTo(Verdict.WAIT);
        assertThat(Canary.judge(new Counts(29, 0, 29, 0), new Counts(30, 0, 30, 0)).verdict()).isEqualTo(Verdict.WAIT);
    }

    @Test
    void whenEveryRequestFailsOnBothTracksTheCanaryIsNotPromoted() {
        var result = Canary.judge(new Counts(90, 90, 0, 0), new Counts(30, 30, 0, 0));
        assertThat(result.verdict()).isEqualTo(Verdict.NO_VERDICT);
        assertThat(Canary.text(result)).contains("the stable pods fail 100.0% of their requests");
    }

    @Test
    void whileTheStablePodsFailThereIsNoVerdictHoweverManyAnswersEachTrackHas() {
        // Both tracks fail three requests in ten, and each has more than thirty answers from before.
        var result = Canary.judge(new Counts(300, 90, 210, 42), new Counts(100, 30, 70, 14));
        assertThat(result.verdict()).isEqualTo(Verdict.NO_VERDICT);
        assertThat(result.verdict().status()).isEqualTo(2);
        assertThat(Canary.text(result)).contains("verdict: NO VERDICT (the stable pods fail 30.0% of their requests");
    }

    @Test
    void aFewErrorsOnTheStablePodsDoNotStopAVerdict() {
        assertThat(Canary.judge(new Counts(300, 6, 294, 59), new Counts(100, 2, 98, 20)).verdict()).isEqualTo(Verdict.PROMOTE);
    }

    @Test
    void aCanaryThatIsClearlyWorseIsRolledBackEvenWhileTheStablePodsFail() {
        assertThat(Canary.judge(new Counts(300, 30, 270, 54), new Counts(100, 40, 60, 12)).verdict()).isEqualTo(Verdict.ROLL_BACK);
    }

    @Test
    void thirtyRequestsWithThreeAnswersAreNotEnoughToPromote() {
        assertThat(Canary.judge(new Counts(90, 0, 90, 18), new Counts(30, 0, 3, 1)).verdict()).isEqualTo(Verdict.WAIT);
    }

    @Test
    void a503CountsAsAnErrorLikeA500() {
        String pod = """
                http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SUCCESS",status="200",uri="/policy/ask"} 5
                http_server_requests_seconds_count{error="none",exception="none",method="POST",outcome="SERVER_ERROR",status="503",uri="/policy/ask"} 7
                """;
        assertThat(Canary.counts(pod)).isEqualTo(new Counts(12, 7, 0, 0));
    }

    @Test
    void oneMoreSentAwayIsNotEnoughToCallItWorse() {
        var stable = new Counts(90, 0, 90, 9);
        var canary = new Counts(30, 0, 30, 4);
        assertThat(Canary.judge(stable, canary).verdict()).isEqualTo(Verdict.PROMOTE);
    }

    /** 100 answers on each track. Three standard errors are far apart; the limit itself is the edge. */
    @Test
    void theLimitIsOneSidedAtFivePercent() {
        // z = (x/100 - 0.10) / sqrt(p(1-p) 2/100): 17 sent away against 10 give 1.45, 18 give 1.63, 19 give 1.80.
        assertThat(Canary.judge(new Counts(100, 0, 100, 10), new Counts(100, 0, 100, 18)).verdict()).isEqualTo(Verdict.PROMOTE);
        assertThat(Canary.judge(new Counts(100, 0, 100, 10), new Counts(100, 0, 100, 19)).verdict()).isEqualTo(Verdict.ROLL_BACK);
    }

    @Test
    void aSnapshotLeavesOnlyWhatWasCountedSinceTheCanaryStarted() {
        var before = new Counts(1_000, 100, 900, 400);
        assertThat(new Counts(1_090, 101, 989, 409).since(before)).isEqualTo(new Counts(90, 1, 89, 9));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new Counts(40, 0, 40, 4).since(before))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("started again");
    }
}
