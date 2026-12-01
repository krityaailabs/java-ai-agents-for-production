package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Proposal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The rows in which proposals wait. Each test has a database of its own, in memory.
 */
class CreditsTest {

    static final String CHECKED = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"description\":\"International roaming pack, 7 days\","
            + "\"chargeAmount\":399.0,\"amount\":399.0,\"reason\":\"Customer says they did not travel.\"}";

    static Parked parked(String runId, int customerId) {
        return new Parked(runId, customerId, "Take the roaming pack off my bill.",
                new Proposal("call_2", "proposeCredit", "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}", CHECKED),
                "{\"format\":1,\"id\":\"" + runId + "\"}");
    }

    final DriverManagerDataSource database = TestDatabase.fresh();

    final JdbcClient jdbc = JdbcClient.create(this.database);

    final Credits credits = TestDatabase.credits(this.database);

    @Test
    void aParkedRunIsARowWithTheChargeAsBillingHasItAndTheRunAsText() {
        String meanwhile = this.credits.park(parked("run-1", 1042));

        Credit one = this.credits.find("run-1").orElseThrow();
        assertThat(one.status()).isEqualTo(Credits.WAITING);
        assertThat(one.customerId()).isEqualTo(1042);
        assertThat(one.request()).isEqualTo("Take the roaming pack off my bill.");
        assertThat(one.billId()).isEqualTo(90311);
        assertThat(one.chargeCode()).isEqualTo("ROAM");
        assertThat(one.chargeAmount()).isEqualTo(new BigDecimal("399.00"));
        assertThat(one.amount()).isEqualTo(new BigDecimal("399.00"));
        assertThat(this.credits.runOf("run-1")).contains("{\"format\":1,\"id\":\"run-1\"}");
        assertThat(meanwhile).isEqualTo("I have asked an adviser to decide on a credit of ₹399.00 for the charge "
                + "\"International roaming pack, 7 days\" on bill 90311. Nothing has been changed yet. Your reference is run-1.");
    }

    @Test
    void whatIsNotACheckedProposalIsNotPutInFrontOfAPerson() {
        var odd = new Parked("run-9", 1042, "Take it off.", new Proposal("call_2", "proposeCredit", "{}", "{\"ok\":true}"), "{}");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.credits.park(odd)).isInstanceOf(IllegalStateException.class);
        assertThat(this.credits.find("run-9")).isEmpty();
    }

    @Test
    void anotherObjectOnTheSameDatabaseSeesTheSameRows() {
        this.credits.park(parked("run-1", 1042));
        this.credits.park(parked("run-2", 1105));

        // What a restart is, as far as this class can tell: a new object, and the same database.
        var afterARestart = TestDatabase.credits(this.database);

        assertThat(afterARestart.waiting()).extracting(Credit::reference).containsExactly("run-1", "run-2");
        assertThat(afterARestart.find("run-3")).isEmpty();
    }

    @Test
    void aDecisionIsWrittenDownWithWhoMadeItAndTheProposalWaitsNoLonger() {
        this.credits.park(parked("run-1", 1042));
        Instant now = Instant.now();

        assertThat(this.credits.decide("run-1", true, "asha.k", TestLogins.IDENTITY, null, now)).isTrue();

        Credit one = this.credits.find("run-1").orElseThrow();
        assertThat(one.status()).isEqualTo(Credits.APPROVED);
        assertThat(one.decidedBy()).isEqualTo("asha.k");
        assertThat(one.decidedAt()).isNotNull();
        assertThat(this.credits.waiting()).isEmpty();
    }

    @Test
    void theSecondDecisionChangesNothingWhateverItSays() {
        this.credits.park(parked("run-1", 1042));
        this.credits.decide("run-1", false, "asha.k", TestLogins.IDENTITY, "The pack was used on 14 October.", Instant.now());

        assertThat(this.credits.decide("run-1", true, "ravi.m", TestLogins.IDENTITY, null, Instant.now())).isFalse();

        Credit one = this.credits.find("run-1").orElseThrow();
        assertThat(one.status()).isEqualTo(Credits.REJECTED);
        assertThat(one.decidedBy()).isEqualTo("asha.k");
        assertThat(one.decidedNote()).isEqualTo("The pack was used on 14 October.");
    }

    @Test
    void whenTwoAdvisersDecideAtTheSameMomentExactlyOneOfThemDecides() throws Exception {
        int proposals = 40;
        for (int n = 0; n < proposals; n++) {
            this.credits.park(parked("run-" + n, 1042));
        }
        try (ExecutorService advisers = Executors.newFixedThreadPool(2)) {
            for (int n = 0; n < proposals; n++) {
                String reference = "run-" + n;
                var together = new CountDownLatch(1);
                List<Future<Boolean>> both = new ArrayList<>();
                for (String adviser : List.of("asha.k", "ravi.m")) {
                    both.add(advisers.submit(() -> {
                        together.await();
                        return this.credits.decide(reference, adviser.equals("asha.k"), adviser, TestLogins.IDENTITY, "Decided by " + adviser, Instant.now());
                    }));
                }
                together.countDown();
                boolean first = both.get(0).get();
                boolean second = both.get(1).get();

                assertThat(first ^ second).as(reference).isTrue();
                Credit one = this.credits.find(reference).orElseThrow();
                // The row says what the winner decided, in every column.
                assertThat(one.decidedBy()).isEqualTo(first ? "asha.k" : "ravi.m");
                assertThat(one.status()).isEqualTo(first ? Credits.APPROVED : Credits.REJECTED);
                assertThat(one.decidedNote()).isEqualTo("Decided by " + one.decidedBy());
            }
        }
    }

    @Test
    void aProposalWhoseTimeIsUpCannotBeDecidedAndIsClosedByTheSweep() {
        this.credits.park(parked("run-1", 1042));
        Instant threeDaysOn = Instant.now().plus(Duration.ofHours(72)).plusSeconds(1);

        // Too late, also when the sweep has not run yet.
        assertThat(this.credits.decide("run-1", true, "asha.k", TestLogins.IDENTITY, null, threeDaysOn)).isFalse();
        assertThat(this.credits.find("run-1").orElseThrow().status()).isEqualTo(Credits.WAITING);

        assertThat(this.credits.expire(threeDaysOn)).isEqualTo(1);
        assertThat(this.credits.find("run-1").orElseThrow().status()).isEqualTo(Credits.EXPIRED);
        assertThat(this.credits.expire(threeDaysOn)).isZero();
    }

    @Test
    void aProposalInTimeIsNotTouchedByTheSweep() {
        this.credits.park(parked("run-1", 1042));

        assertThat(this.credits.expire(Instant.now().plus(Duration.ofHours(71)))).isZero();
        assertThat(this.credits.decide("run-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now().plus(Duration.ofHours(71)))).isTrue();
    }

    @Test
    void theAdviserSeesThatAnotherProposalIsOpenForTheSameCharge() {
        this.credits.park(parked("run-1", 1042));
        this.credits.park(parked("run-2", 1042));
        this.credits.park(parked("run-3", 1042));
        this.credits.decide("run-3", false, "asha.k", TestLogins.IDENTITY, "Asked twice.", Instant.now());

        // The customer asked three times. One was turned down. Each of the other two shows that there is one more.
        assertThat(this.credits.waiting()).extracting(Credit::sameCharge).containsExactly(1, 1);
        assertThat(this.credits.find("run-3").orElseThrow().sameCharge()).isEqualTo(2);
    }

    @Test
    void everyStatusHasASentenceOfOursForTheCustomer() {
        this.credits.park(parked("run-1", 1042));
        this.credits.park(parked("run-2", 1042));
        this.credits.park(parked("run-3", 1042));
        this.credits.decide("run-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now());
        this.credits.decide("run-2", false, "asha.k", TestLogins.IDENTITY, "The pack was used on 14 October.", Instant.now());
        this.credits.expire(Instant.now().plus(Duration.ofHours(73)));

        assertThat(Credits.sentence(this.credits.find("run-1").orElseThrow())).contains("approved", "₹399.00", "It is being applied");
        assertThat(Credits.sentence(this.credits.find("run-2").orElseThrow())).contains("decided against it", "The pack was used on 14 October.");
        assertThat(Credits.sentence(this.credits.find("run-3").orElseThrow())).contains("Nobody decided in time", "ask again");
        // Section 17: a request that found another proposal open for its charge.
        Credit run3 = this.credits.find("run-3").orElseThrow();
        Credit duplicate = new Credit("run-4", 1042, run3.request(), run3.billId(), run3.chargeCode(), run3.description(),
                run3.chargeAmount(), run3.amount(), run3.reason(), Credits.DUPLICATE, run3.since(), null, null, null, 0, null,
                null, "run-1", null, null);
        assertThat(Credits.sentence(duplicate)).isEqualTo("You have asked about this charge already. Your request for a credit "
                + "for the charge \"International roaming pack, 7 days\" on bill 90311 is open under reference run-1. Nothing new was added.");
    }

}
