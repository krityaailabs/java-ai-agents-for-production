package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import mobile.nimbus.assistant.credit.CreditAudit.Entry;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The audit trail: what is in it, that it is written together with the change it describes, and
 * that a change to it afterwards shows.
 */
class CreditAuditTest {

    final DriverManagerDataSource database = TestDatabase.fresh();

    final JdbcClient jdbc = JdbcClient.create(this.database);

    final CreditAudit audit = new CreditAudit(this.jdbc);

    final Credits credits = TestDatabase.credits(this.database);

    /** A proposal that was approved, written into billing and answered: the whole way. */
    String approvedAndAnswered() {
        this.credits.park(CreditsTest.parked("run-1", 1042));
        this.credits.decide("run-1", true, "asha.k", TestLogins.IDENTITY, "Roaming log shows no use.", Instant.now());
        this.credits.settled("run-1", Credits.APPLIED, null, Instant.now());
        this.credits.answered("run-1", "Your credit of ₹399.00 has been approved.", true, Instant.now());
        return "run-1";
    }

    @Test
    void theTrailOfACreditSaysWhatHappenedInOrderAndWhoDidIt() {
        List<Entry> trail = this.audit.of(approvedAndAnswered());

        assertThat(trail).extracting(Entry::seq).containsExactly(1, 2, 3, 4);
        assertThat(trail).extracting(Entry::event).containsExactly("PROPOSED", "DECIDED", "APPLIED", "ANSWERED");
        assertThat(trail).extracting(Entry::actor).containsExactly("credit-agent", "asha.k", "credit-desk", "credit-agent");
        // The proposal: what the model asked for, and beside it what billing had.
        assertThat(trail.get(0).detail()).contains("\"proposedByTheModel\"", "\"checkedAgainstBilling\"",
                "\"request\":\"Take the roaming pack off my bill.\"");
        // The decision: the name, and what kind of name it is.
        assertThat(trail.get(1).detail()).contains("\"decision\":\"APPROVED\"", "Roaming log shows no use.", TestLogins.IDENTITY);
        // The credit: what went to billing, under which reference, and on whose yes.
        assertThat(trail.get(2).detail()).contains("\"amount\":399.00", "\"approvedBy\":\"asha.k\"", "\"referenceSentToBilling\":\"run-1\"");
        assertThat(trail.get(3).detail()).contains("Your credit of ₹399.00 has been approved.", "the model, and checked");
    }

    @Test
    void anUntouchedTrailFitsFromItsFirstEntryToItsLast() {
        assertThat(this.audit.firstBroken(approvedAndAnswered())).isEmpty();
        assertThat(this.audit.of("run-1").getFirst().previous()).isEmpty();
        assertThat(this.audit.of("run-1").get(2).previous()).isEqualTo(this.audit.of("run-1").get(1).hash());
    }

    @Test
    void anEntryThatIsChangedAfterwardsNoLongerFits() {
        approvedAndAnswered();

        // Somebody with access to the database makes the decision somebody else's.
        this.jdbc.sql("UPDATE asst_credit_audit SET actor = 'ravi.m' WHERE credit_id = 'run-1' AND seq = 2").update();

        assertThat(this.audit.firstBroken("run-1")).contains(2);
    }

    @Test
    void anEntryThatIsTakenOutLeavesAGapThatShows() {
        approvedAndAnswered();

        this.jdbc.sql("DELETE FROM asst_credit_audit WHERE credit_id = 'run-1' AND seq = 3").update();

        assertThat(this.audit.firstBroken("run-1")).contains(3);
    }

    @Test
    void aTrailThatIsCutShortAtItsEndShowsToo() {
        approvedAndAnswered();

        this.jdbc.sql("DELETE FROM asst_credit_audit WHERE credit_id = 'run-1' AND seq = 4").update();
        assertThat(this.audit.firstBroken("run-1")).contains(4);

        this.jdbc.sql("DELETE FROM asst_credit_audit WHERE credit_id = 'run-1'").update();
        assertThat(this.audit.firstBroken("run-1")).contains(1);
    }

    @Test
    void textCannotBeMovedFromOneFieldOfAnEntryIntoTheNextWithoutChangingItsFingerprint() {
        assertThat(CreditAudit.fingerprint("", "run-1", 1, "t", "DECIDED", "asha.k\n{}", "x"))
            .isNotEqualTo(CreditAudit.fingerprint("", "run-1", 1, "t", "DECIDED", "asha.k", "{}\nx"));
    }

    @Test
    void whoeverRewritesTheLastEntryAndItsFingerprintIsNotCaughtByTheTableAlone() {
        approvedAndAnswered();
        Entry last = this.audit.of("run-1").getLast();
        String other = "{\"answer\":\"Something else.\"}";

        // The limit of a chain that is kept in one place: the last link can be made to fit again.
        String forged = CreditAudit.fingerprint(last.previous(), "run-1", 4, last.at(), last.event(), last.actor(), other);
        this.jdbc.sql("UPDATE asst_credit_audit SET detail = ?, hash = ? WHERE credit_id = 'run-1' AND seq = 4").params(other, forged).update();
        // Rewriting the entry alone is caught, by the proposal's own note of where its trail ends.
        assertThat(this.audit.firstBroken("run-1")).contains(5);
        // So whoever does this rewrites that note as well. They can: it is in the same database.
        this.jdbc.sql("UPDATE asst_credit SET trail_hash = ? WHERE id = 'run-1'").param(forged).update();

        assertThat(this.audit.firstBroken("run-1")).isEmpty();
        // What catches it is the fingerprint that went somewhere else when the entry was written: the log line.
        assertThat(this.audit.of("run-1").getLast().hash()).isNotEqualTo(last.hash());
    }

    @Test
    void aDecisionThatLostLeavesNoEntry() {
        this.credits.park(CreditsTest.parked("run-1", 1042));
        this.credits.decide("run-1", false, "asha.k", TestLogins.IDENTITY, "Used on 14 October.", Instant.now());

        this.credits.decide("run-1", true, "ravi.m", TestLogins.IDENTITY, null, Instant.now());

        assertThat(this.audit.of("run-1")).extracting(Entry::event).containsExactly("PROPOSED", "DECIDED");
        assertThat(this.audit.of("run-1").getLast().actor()).isEqualTo("asha.k");
    }

    @Test
    void anAttemptThatBillingDidNotConfirmIsInTheTrailWithoutItsMessage() {
        this.credits.park(CreditsTest.parked("run-1", 1042));
        this.credits.decide("run-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now());

        this.credits.notConfirmed("run-1", "IllegalStateException", Instant.now());
        this.credits.notConfirmed("run-1", "IllegalStateException", Instant.now());

        assertThat(this.audit.of("run-1")).extracting(Entry::event).containsExactly("PROPOSED", "DECIDED", "NOT_CONFIRMED", "NOT_CONFIRMED");
        assertThat(this.audit.firstBroken("run-1")).isEmpty();
    }

    @Test
    void anEntryOutsideATransactionOrForAProposalThatIsNotThereIsNotWritten() {
        this.credits.park(CreditsTest.parked("run-1", 1042));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.audit.append("run-1", "DECIDED", "asha.k", "{}", Instant.now()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("in the transaction of the change");
        var together = new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(this.database));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> together.executeWithoutResult(
                transaction -> this.audit.append("no-such-run", "DECIDED", "asha.k", "{}", Instant.now())))
            .isInstanceOf(org.springframework.dao.EmptyResultDataAccessException.class);
        assertThat(this.audit.of("run-1")).hasSize(1);
    }

    @Test
    void aProposalThatExpiresHasAnEntryForIt() {
        this.credits.park(CreditsTest.parked("run-1", 1042));

        this.credits.expire(Instant.now().plus(Duration.ofHours(73)));

        assertThat(this.audit.of("run-1")).extracting(Entry::event).containsExactly("PROPOSED", "EXPIRED");
        assertThat(this.audit.of("run-1").getLast().actor()).isEqualTo("sweep");
        // The conversation goes with the proposal. The trail stays.
        assertThat(this.credits.runOf("run-1")).contains("");
    }

    @Test
    void whenTheEntryCannotBeWrittenTheChangeIsNotMadeEither() {
        // A trail that fails when it is asked to write a decision.
        var failing = new CreditAudit(this.jdbc) {
            @Override
            public void append(String reference, String event, String actor, String detail, Instant at) {
                if (event.equals("DECIDED")) {
                    throw new IllegalStateException("the audit table cannot be written");
                }
                super.append(reference, event, actor, detail, at);
            }
        };
        var withFailingTrail = new Credits(this.jdbc, new DataSourceTransactionManager(this.database), failing, Duration.ofHours(72));
        withFailingTrail.park(CreditsTest.parked("run-1", 1042));

        assertThatThrownBy(() -> withFailingTrail.decide("run-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now()))
            .isInstanceOf(IllegalStateException.class);

        // No decision without its entry: the proposal still waits, and somebody can decide it later.
        assertThat(this.credits.find("run-1").orElseThrow().status()).isEqualTo(Credits.WAITING);
        assertThat(this.credits.find("run-1").orElseThrow().decidedBy()).isNull();
    }

}
