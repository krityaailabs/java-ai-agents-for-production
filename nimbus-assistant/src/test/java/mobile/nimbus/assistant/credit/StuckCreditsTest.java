package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.core.IntervalFunction;
import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Proposal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Section 17: the job that writes approved credits that nobody wrote. */
class StuckCreditsTest {

    final DriverManagerDataSource database = TestDatabase.fresh();

    final Credits credits = TestDatabase.credits(this.database);

    final CreditAudit audit = new CreditAudit(JdbcClient.create(this.database));

    /** Every reference that reached billing. */
    final List<String> written = new CopyOnWriteArrayList<>();

    final AtomicBoolean billingIsDown = new AtomicBoolean();

    final CircuitBreaker breaker = CircuitBreaker.ofDefaults("credit-write");

    final CreditDesk desk = new CreditDesk(this.credits, credit -> {
        if (this.billingIsDown.get()) {
            throw new DeskWriter.OutcomeUnknown("The tools server could not say whether billing took the credit");
        }
        this.written.add(credit.reference());
    }, null);

    /** A job that takes a credit at once, holds it for a minute, tries it 3 times, and waits 10 minutes, then 20, between tries. */
    StuckCredits job(Duration after) {
        return new StuckCredits(this.credits, this.desk, this.breaker, after, Duration.ofMinutes(1), 3, 10,
                IntervalFunction.ofExponentialBackoff(Duration.ofMinutes(10), 2.0));
    }

    /** An approved proposal on a bill of its own. Its run is empty, so the customer's answer is a sentence of ours. */
    String approved(String reference, int billId) {
        String checked = CreditsTest.CHECKED.replace("\"billId\":90311", "\"billId\":" + billId);
        this.credits.park(new Parked(reference, 1042, "Take the roaming pack off my bill.",
                new Proposal("call_2", "proposeCredit", "{}", checked), ""));
        // A second ago: the database keeps microseconds, and a claim in the same microsecond could be "before" it.
        this.credits.decide(reference, true, "asha.k", TestLogins.IDENTITY, null, Instant.now().minusSeconds(1));
        return reference;
    }

    @Test
    void anApprovedCreditThatNobodyWroteIsWrittenByThePassAndTheCustomerAnswered() {
        approved("stuck-1", 91001);

        job(Duration.ZERO).pass();

        assertThat(this.written).containsExactly("stuck-1");
        assertThat(this.credits.find("stuck-1").orElseThrow().status()).isEqualTo(Credits.APPLIED);
        assertThat(this.credits.find("stuck-1").orElseThrow().answer()).contains("It will show on your next bill.");
    }

    @Test
    void aCreditDecidedAMomentAgoIsLeftToTheRequestThatDecidedIt() {
        approved("fresh-1", 91002);

        job(Duration.ofMinutes(1)).pass();

        assertThat(this.written).isEmpty();
        assertThat(this.credits.find("fresh-1").orElseThrow().status()).isEqualTo(Credits.APPROVED);
    }

    @Test
    void aCreditThatIsStillNotWrittenWaitsBeforeItsNextTryAndAfterTheLastTryIsAPersons() {
        approved("down-1", 91003);
        this.billingIsDown.set(true);
        StuckCredits job = job(Duration.ZERO);

        job.pass();
        // The next try is ten minutes away: a second pass now leaves the credit alone.
        job.pass();
        assertThat(this.credits.triesOf("down-1")).isEqualTo(1);

        // Two more tries, each when it is due.
        for (int n = 0; n < 2; n++) {
            JdbcClient.create(this.database).sql("UPDATE asst_credit SET next_try_at = ? WHERE id = 'down-1'")
                .param(java.sql.Timestamp.from(Instant.now().minusSeconds(1))).update();
            job.pass();
        }
        assertThat(this.credits.triesOf("down-1")).isEqualTo(3);
        JdbcClient.create(this.database).sql("UPDATE asst_credit SET next_try_at = ? WHERE id = 'down-1'")
            .param(java.sql.Timestamp.from(Instant.now().minusSeconds(1))).update();
        job.pass();

        // Three tries, no more, and the trail says once that a person must look.
        assertThat(this.credits.triesOf("down-1")).isEqualTo(3);
        assertThat(this.credits.leftForAPerson(3)).extracting(Credits.Credit::reference).containsExactly("down-1");
        assertThat(this.audit.of("down-1")).extracting(CreditAudit.Entry::event).filteredOn("LEFT_FOR_A_PERSON"::equals).hasSize(1);
        assertThat(this.audit.of("down-1")).extracting(CreditAudit.Entry::event).filteredOn("NOT_CONFIRMED"::equals).hasSize(3);
        assertThat(this.credits.find("down-1").orElseThrow().status()).isEqualTo(Credits.APPROVED);
    }

    @Test
    void whileTheBreakerIsOpenNothingIsClaimed() {
        approved("open-1", 91004);
        this.breaker.transitionToOpenState();

        job(Duration.ZERO).pass();

        assertThat(this.written).isEmpty();
        assertThat(this.credits.triesOf("open-1")).isZero();
    }

    @Test
    void whenTheBreakersTimeIsUpItIsHalfOpenWithoutACallAndThePassMakesItsOneTrial() throws Exception {
        // The breaker of the desk, opened, for a short time: nothing calls billing while it is open, the job least of all.
        CircuitBreaker breaker = CircuitBreaker.of("credit-write", PatientWriter.breaker(10, 4, 50, java.time.Duration.ofMillis(300),
                java.time.Clock.systemUTC()));
        breaker.transitionToOpenState();
        approved("trial-1", 91008);
        StuckCredits job = new StuckCredits(this.credits, this.desk, breaker, Duration.ZERO, Duration.ofMinutes(1), 3, 10,
                IntervalFunction.ofExponentialBackoff(Duration.ofMinutes(10), 2.0));

        job.pass();
        assertThat(this.written).isEmpty();
        for (int n = 0; n < 50 && breaker.getState() == CircuitBreaker.State.OPEN; n++) {
            Thread.sleep(50);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        job.pass();

        assertThat(this.written).containsExactly("trial-1");
    }

    @Test
    void aClaimThatWasNeverFinishedIsClaimedAgainWhenItsLeaseIsOverAndNotBefore() {
        approved("lease-1", 91005);
        Instant now = Instant.now();

        // An instance claims the credit, and dies before it writes.
        assertThat(this.credits.claimStuck(now, Duration.ZERO, Duration.ofMinutes(1), 3, 10)).containsExactly("lease-1");

        assertThat(this.credits.claimStuck(now.plusSeconds(59), Duration.ZERO, Duration.ofMinutes(1), 3, 10)).isEmpty();
        assertThat(this.credits.claimStuck(now.plusSeconds(61), Duration.ZERO, Duration.ofMinutes(1), 3, 10)).containsExactly("lease-1");
        assertThat(this.credits.triesOf("lease-1")).isEqualTo(2);
    }

    @Test
    void onlyApprovedCreditsAreEverClaimed() {
        approved("applied-1", 91006);
        this.credits.settled("applied-1", Credits.APPLIED, null, Instant.now());
        String checked = CreditsTest.CHECKED.replace("\"billId\":90311", "\"billId\":91007");
        this.credits.park(new Parked("waiting-1", 1042, "Take it off.", new Proposal("call_2", "proposeCredit", "{}", checked), ""));

        assertThat(this.credits.claimStuck(Instant.now(), Duration.ZERO, Duration.ofMinutes(1), 3, 10)).isEmpty();
    }

    @Test
    void everyCreditOfAPassHasALeaseOfItsOwn() {
        approved("each-1", 91011);
        approved("each-2", 91012);
        var jdbc = JdbcClient.create(this.database);
        List<String> secondWhileFirstIsWritten = new CopyOnWriteArrayList<>();
        CreditDesk looking = new CreditDesk(this.credits, credit -> {
            if (credit.reference().equals("each-1")) {
                // While the first is written, the second is not claimed yet: no try counted, no lease set.
                secondWhileFirstIsWritten.add(jdbc.sql("SELECT COALESCE(tries, 0) || ' ' || COALESCE(CAST(next_try_at AS VARCHAR), 'none') FROM asst_credit WHERE id = 'each-2'")
                    .query(String.class).single());
            }
            this.written.add(credit.reference());
        }, null);

        new StuckCredits(this.credits, looking, this.breaker, Duration.ZERO, Duration.ofMinutes(1), 3, 10,
                IntervalFunction.ofExponentialBackoff(Duration.ofMinutes(10), 2.0)).pass();

        assertThat(this.written).containsExactly("each-1", "each-2");
        assertThat(secondWhileFirstIsWritten).containsExactly("0 none");
    }

    @Test
    void whenTheBreakerOpensDuringAPassTheCreditThatWasNotTriedGetsItsTryBackAndThePassEnds() {
        approved("open-2", 91013);
        approved("open-3", 91014);
        CreditDesk refused = new CreditDesk(this.credits, credit -> {
            throw io.github.resilience4j.circuitbreaker.CallNotPermittedException.createCallNotPermittedException(this.breaker);
        }, null);
        StuckCredits job = new StuckCredits(this.credits, refused, this.breaker, Duration.ZERO, Duration.ofMinutes(1), 3, 10,
                IntervalFunction.ofExponentialBackoff(Duration.ofMinutes(10), 2.0));

        job.pass();

        // Billing was never asked: no try is counted, and the second credit was not even claimed.
        assertThat(this.credits.triesOf("open-2")).isZero();
        assertThat(this.credits.triesOf("open-3")).isZero();
    }

    @Test
    void aWorkerWhoseLeaseRanOutChangesNothingOfTheNextClaim() {
        approved("stale-1", 91015);
        Instant first = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        this.credits.claimStuck(first, Duration.ZERO, Duration.ofMinutes(1), 3, 1);
        // The first worker is slow; its lease runs out, and a second worker claims the credit.
        Instant second = first.plusSeconds(61);
        assertThat(this.credits.claimStuck(second, Duration.ZERO, Duration.ofMinutes(1), 3, 1)).containsExactly("stale-1");

        boolean mine = this.credits.tryAgainAt("stale-1", first.plus(Duration.ofMinutes(1)), Instant.now(), 3, Instant.now());

        assertThat(mine).isFalse();
        assertThat(JdbcClient.create(this.database).sql("SELECT next_try_at FROM asst_credit WHERE id = 'stale-1'")
            .query(java.sql.Timestamp.class).single().toInstant()).isEqualTo(second.plus(Duration.ofMinutes(1)));
    }
}
