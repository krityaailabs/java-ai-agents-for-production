package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.zaxxer.hikari.HikariDataSource;
import mobile.nimbus.assistant.credit.Credits.Credit;
import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Proposal;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * "Exactly one of them" is a promise that the database keeps, not our code. So it is tried against
 * the database that runs in production, and not only against the one in memory: PostgreSQL, in a
 * container, with several connections at once.
 */
@Testcontainers
class CreditsOnPostgresTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static Credits credits;

    static CreditAudit audit;

    @BeforeAll
    static void theTablesOfTheAssistant() {
        var source = source();
        // The two files in the order that the service runs them (section 17 added the second).
        var schema = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("schema-postgresql.sql"));
        schema.execute(source);
        // A second start of the service runs the same file again. Nothing in it may fail then.
        schema.execute(source);
        credits = TestDatabase.credits(source);
        audit = new CreditAudit(JdbcClient.create(source));
    }

    @Test
    void whenTwoAdvisersDecideAtTheSameMomentExactlyOneOfThemDecides() throws Exception {
        try (ExecutorService advisers = Executors.newFixedThreadPool(2)) {
            for (int n = 0; n < 40; n++) {
                String reference = "decide-" + n;
                credits.park(onBill(reference, 91000 + n));
                var together = new CountDownLatch(1);
                List<Future<Boolean>> both = new ArrayList<>();
                for (String adviser : List.of("asha.k", "ravi.m")) {
                    both.add(advisers.submit(() -> {
                        together.await();
                        return credits.decide(reference, adviser.equals("asha.k"), adviser, TestLogins.IDENTITY, "Decided by " + adviser, Instant.now());
                    }));
                }
                together.countDown();
                boolean first = both.get(0).get();
                boolean second = both.get(1).get();

                assertThat(first ^ second).as(reference).isTrue();
                Credit one = credits.find(reference).orElseThrow();
                assertThat(one.decidedBy()).isEqualTo(first ? "asha.k" : "ravi.m");
                assertThat(one.status()).isEqualTo(first ? Credits.APPROVED : Credits.REJECTED);
                // One decision in the row, and one in the trail: the same one.
                assertThat(audit.of(reference)).extracting(CreditAudit.Entry::event).containsExactly("PROPOSED", "DECIDED");
                assertThat(audit.of(reference).getLast().actor()).isEqualTo(one.decidedBy());
                assertThat(audit.firstBroken(reference)).isEmpty();
            }
        }
    }

    @Test
    void anAnswerIsWrittenDownOnceWhenTwoCallersBringOne() throws Exception {
        try (ExecutorService callers = Executors.newFixedThreadPool(2)) {
            for (int n = 0; n < 40; n++) {
                String reference = "answer-" + n;
                credits.park(onBill(reference, 96000 + n));
                credits.decide(reference, false, "asha.k", TestLogins.IDENTITY, "The pack was used.", Instant.now());
                var together = new CountDownLatch(1);
                List<Future<Boolean>> both = new ArrayList<>();
                for (String answer : List.of("the first answer", "the second answer")) {
                    both.add(callers.submit(() -> {
                        together.await();
                        return credits.answered(reference, answer, true, Instant.now());
                    }));
                }
                together.countDown();
                boolean first = both.get(0).get();
                boolean second = both.get(1).get();

                assertThat(first ^ second).as(reference).isTrue();
                assertThat(credits.find(reference).orElseThrow().answer()).isEqualTo(first ? "the first answer" : "the second answer");
            }
        }
    }

    @Test
    void aProposalIsDecidedOrItExpiresAndNeverBoth() throws Exception {
        // The sweep and an adviser reach the same proposal at the very moment its time is up.
        try (ExecutorService callers = Executors.newFixedThreadPool(2)) {
            for (int n = 0; n < 40; n++) {
                String reference = "late-" + n;
                credits.park(onBill(reference, 97000 + n));
                Instant since = credits.find(reference).orElseThrow().since();
                // One of the two is a hair before the limit, the other a hair after: both statements are true for their caller.
                Instant justInTime = since.plus(Duration.ofHours(72)).minusMillis(1);
                Instant justTooLate = since.plus(Duration.ofHours(72)).plusMillis(1);
                var together = new CountDownLatch(1);
                Future<Boolean> decided = callers.submit(() -> {
                    together.await();
                    return credits.decide(reference, true, "asha.k", TestLogins.IDENTITY, null, justInTime);
                });
                Future<Integer> expired = callers.submit(() -> {
                    together.await();
                    return credits.expire(justTooLate);
                });
                together.countDown();

                boolean wasDecided = decided.get();
                int wasExpired = expired.get();
                assertThat(wasDecided ? 0 : 1).as(reference).isEqualTo(wasExpired);
                assertThat(credits.find(reference).orElseThrow().status()).isEqualTo(wasDecided ? Credits.APPROVED : Credits.EXPIRED);
                // One of the two is in the trail, after the proposal, and the trail fits.
                assertThat(audit.of(reference)).extracting(CreditAudit.Entry::event).containsExactly("PROPOSED", wasDecided ? "DECIDED" : "EXPIRED");
                assertThat(audit.firstBroken(reference)).isEmpty();
            }
        }
    }

    // Section 17: one open proposal for one charge.

    /** A proposal for the roaming pack of the bill given. Each bill is a charge of its own. */
    static Parked onBill(String runId, int billId) {
        String checked = CreditsTest.CHECKED.replace("\"billId\":90311", "\"billId\":" + billId);
        return new Parked(runId, 1042, "Take the roaming pack off my bill.",
                new Proposal("call_2", "proposeCredit", "{\"billId\":" + billId + ",\"chargeCode\":\"ROAM\",\"amount\":399}", checked),
                "{\"format\":1,\"id\":\"" + runId + "\"}");
    }

    @Test
    void twentyRequestsForOneChargeAtTheSameMomentOpenOneProposal() throws Exception {
        List<String> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        var together = new CountDownLatch(1);
        List<Future<?>> asked = new ArrayList<>();
        try (ExecutorService customers = Executors.newFixedThreadPool(20)) {
            for (int n = 0; n < 20; n++) {
                String reference = "twenty-" + n;
                asked.add(customers.submit(() -> {
                    together.await();
                    said.add(credits.park(onBill(reference, 92000)));
                    return null;
                }));
            }
            together.countDown();
        }
        // A request that failed fails the test with its own exception, and not later as a credit that is missing.
        for (Future<?> one : asked) {
            one.get();
        }

        List<Credit> all = new ArrayList<>();
        for (int n = 0; n < 20; n++) {
            all.add(credits.find("twenty-" + n).orElseThrow());
        }
        List<Credit> open = all.stream().filter(one -> one.status().equals(Credits.WAITING)).toList();
        assertThat(open).hasSize(1);
        String theOne = open.getFirst().reference();
        // The other nineteen are kept, closed, and each names the one that is open. None of them holds a run.
        assertThat(all.stream().filter(one -> one.status().equals(Credits.DUPLICATE))).hasSize(19)
            .allSatisfy(one -> assertThat(one.sameAs()).isEqualTo(theOne));
        assertThat(said).hasSize(20).filteredOn(text -> text.contains("Nothing new was added")).hasSize(19)
            .allSatisfy(text -> assertThat(text).contains(theOne));
        for (Credit one : all) {
            assertThat(audit.firstBroken(one.reference())).isEmpty();
            if (one.status().equals(Credits.DUPLICATE)) {
                assertThat(credits.runOf(one.reference())).contains("");
                assertThat(audit.of(one.reference())).extracting(CreditAudit.Entry::event).containsExactly("PROPOSED", "DUPLICATE");
            }
        }
        // The adviser's list shows one proposal for the charge, and counts no other.
        assertThat(credits.waiting()).filteredOn(one -> one.billId() == 92000).singleElement()
            .satisfies(one -> assertThat(one.sameCharge()).isZero());
        credits.decide(theOne, false, "asha.k", TestLogins.IDENTITY, "Done with.", Instant.now());
    }

    @Test
    void twoInstancesThatLookForStuckCreditsAtTheSameMomentNeverClaimTheSameOne() throws Exception {
        for (int n = 0; n < 30; n++) {
            credits.park(onBill("stuck-" + n, 95000 + n));
            credits.decide("stuck-" + n, true, "asha.k", TestLogins.IDENTITY, null, Instant.now().minusSeconds(120));
        }
        List<String> claimed = new java.util.concurrent.CopyOnWriteArrayList<>();
        var together = new CountDownLatch(1);
        List<Future<?>> passes = new ArrayList<>();
        try (ExecutorService instances = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 2; i++) {
                passes.add(instances.submit(() -> {
                    together.await();
                    // Small passes, many of them, so that the two meet on the same rows.
                    for (int pass = 0; pass < 10; pass++) {
                        claimed.addAll(credits.claimStuck(Instant.now(), Duration.ofMinutes(1), Duration.ofMinutes(5), 8, 3));
                    }
                    return null;
                }));
            }
            together.countDown();
        }
        for (Future<?> one : passes) {
            one.get();
        }

        // All thirty, each once: a row that one instance had locked was passed over by the other, and then held by its lease.
        assertThat(claimed).filteredOn(reference -> reference.startsWith("stuck-")).hasSize(30).doesNotHaveDuplicates();
    }

    // Section 17: two instances of the service in two time zones, or one on each side of a change to summer time.
    @Test
    void aTimeWrittenInOneZoneIsTheSameInstantInAnotherAndForTheDatabase() {
        java.util.TimeZone before = java.util.TimeZone.getDefault();
        try {
            // An instance west of UTC approves a credit, thirty seconds ago.
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"));
            credits.park(onBill("zone-1", 96800));
            credits.decide("zone-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now().minusSeconds(30));

            // An instance east of UTC looks for credits decided over a minute ago. For it, too, this one is not.
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata"));
            assertThat(credits.claimStuck(Instant.now(), Duration.ofMinutes(1), Duration.ofMinutes(5), 8, 50)).doesNotContain("zone-1");
            // A minute later it is, and it claims it: the next try is due when the lease ends, in five minutes.
            assertThat(credits.claimStuck(Instant.now().plusSeconds(60), Duration.ofMinutes(1), Duration.ofMinutes(5), 8, 50)).contains("zone-1");

            // Back in the west, the lease holds; and by the database's own clock it ends about six minutes from now.
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"));
            assertThat(credits.claimStuck(Instant.now(), Duration.ofMinutes(1), Duration.ofMinutes(5), 8, 50)).doesNotContain("zone-1");
            assertThat(JdbcClient.create(source()).sql("SELECT EXTRACT(EPOCH FROM next_try_at - now()) FROM asst_credit WHERE id = 'zone-1'")
                .query(Double.class).single()).isBetween(300.0, 360.0);
        }
        finally {
            java.util.TimeZone.setDefault(before);
        }
    }

    @Test
    void aProposalThatIsApprovedAndNotWrittenYetIsStillOpen() {
        credits.park(onBill("approved-1", 93000));
        credits.decide("approved-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now());

        credits.park(onBill("approved-2", 93000));

        assertThat(credits.find("approved-2").orElseThrow().status()).isEqualTo(Credits.DUPLICATE);
        assertThat(credits.find("approved-2").orElseThrow().sameAs()).isEqualTo("approved-1");
    }

    @Test
    void onceAProposalIsClosedTheSameChargeCanBeAskedAboutAgain() {
        credits.park(onBill("closed-1", 94000));
        credits.decide("closed-1", false, "asha.k", TestLogins.IDENTITY, "The pack was used.", Instant.now());
        credits.park(onBill("closed-2", 94000));
        credits.decide("closed-2", true, "asha.k", TestLogins.IDENTITY, null, Instant.now());
        credits.settled("closed-2", Credits.APPLIED, null, Instant.now());

        credits.park(onBill("closed-3", 94000));

        // A charge that was turned down, or credited, can be asked about again. Whether a second credit is right is the
        // adviser's question, and the rule that all credits on a charge are at most the charge is the tools server's.
        assertThat(credits.find("closed-3").orElseThrow().status()).isEqualTo(Credits.WAITING);
        assertThat(credits.find("closed-3").orElseThrow().sameCharge()).isEqualTo(1);
        credits.decide("closed-3", false, "asha.k", TestLogins.IDENTITY, "Done with.", Instant.now());
    }

    @Test
    void aDatabaseWithTwoOpenProposalsForOneChargeIsRepairedWhenTheServiceStartsAgain() {
        // A database from before section 17: the index is not there, and two proposals for one charge wait.
        JdbcClient.create(source()).sql("DROP INDEX asst_credit_open_charge_ux").update();
        credits.park(onBill("old-1", 97500));
        credits.park(onBill("old-2", 97500));

        // The service starts again: the two files run.
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("schema-postgresql.sql")).execute(source());

        assertThat(credits.find("old-1").orElseThrow().status()).isEqualTo(Credits.WAITING);
        assertThat(credits.find("old-2").orElseThrow().status()).isEqualTo(Credits.DUPLICATE);
        assertThat(credits.find("old-2").orElseThrow().sameAs()).isEqualTo("old-1");
        // And the index is there again: a third request is a duplicate as well.
        credits.park(onBill("old-3", 97500));
        assertThat(credits.find("old-3").orElseThrow().status()).isEqualTo(Credits.DUPLICATE);
        credits.decide("old-1", false, "asha.k", TestLogins.IDENTITY, "Done with.", Instant.now());
    }

    // Section 17: a run's lease, written by an instance in one zone and read by one in another, and by the database.
    @Test
    void aLiveRunIsNotTakenOverByAnInstanceInAnotherTimeZone() {
        java.util.TimeZone before = java.util.TimeZone.getDefault();
        Runs runs = new Runs(JdbcClient.create(source()), new org.springframework.jdbc.datasource.DataSourceTransactionManager(source()),
                Duration.ofMinutes(2));
        String runId = java.util.UUID.randomUUID().toString();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"));
            runs.save(runId, 1043, "{}", Runs.newOwner());

            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata"));
            assertThat(runs.takeOver(Instant.now(), 50)).extracting(Runs.Kept::id).doesNotContain(runId);
            assertThat(JdbcClient.create(source()).sql("SELECT EXTRACT(EPOCH FROM lease_until - now()) FROM asst_run WHERE id = ?")
                .param(runId).query(Double.class).single()).isBetween(100.0, 120.0);
        }
        finally {
            java.util.TimeZone.setDefault(before);
        }
    }

    static HikariDataSource pool;

    /**
     * A pool, as the service has. A new connection for every statement (DriverManagerDataSource) leaves each closed
     * one in TIME_WAIT for two minutes; after a few runs in a row the machine has no local port left, and a request
     * fails with "Address already in use" (final pass, 2026-12-12). Twenty-five: the twenty requests of one test at once.
     */
    static synchronized HikariDataSource source() {
        if (pool == null) {
            pool = new HikariDataSource();
            pool.setJdbcUrl(postgres.getJdbcUrl());
            pool.setUsername(postgres.getUsername());
            pool.setPassword(postgres.getPassword());
            pool.setMaximumPoolSize(25);
        }
        return pool;
    }

    @AfterAll
    static void closeThePool() {
        if (pool != null) {
            pool.close();
        }
    }

    @Test
    void aCreditThatAnotherInstanceHasLockedIsPassedOverAndNotWaitedFor() throws Exception {
        credits.park(onBill("locked-1", 96500));
        credits.decide("locked-1", true, "asha.k", TestLogins.IDENTITY, null, Instant.now().minusSeconds(120));
        credits.park(onBill("locked-2", 96501));
        credits.decide("locked-2", true, "asha.k", TestLogins.IDENTITY, null, Instant.now().minusSeconds(120));
        try (java.sql.Connection other = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            // Another instance holds the first credit's row, in a transaction that is still open.
            other.setAutoCommit(false);
            other.createStatement().executeQuery("SELECT id FROM asst_credit WHERE id = 'locked-1' FOR UPDATE");
            long started = System.nanoTime();

            List<String> claimed = credits.claimStuck(Instant.now(), Duration.ofMinutes(1), Duration.ofMinutes(5), 8, 50);

            // Without SKIP LOCKED this claim would wait for the other transaction, here for ever.
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            assertThat(claimed).contains("locked-2").doesNotContain("locked-1");
            other.rollback();
        }
    }

    // Section 17: two requests under one key, on two instances, at the same moment.
    @Test
    void twentyRequestsUnderOneKeyAtTheSameMomentStartOneRun() throws Exception {
        var source = source();
        Runs runs = new Runs(JdbcClient.create(source), new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),
                Duration.ofMinutes(2));
        var together = new CountDownLatch(1);
        List<Future<Boolean>> started = new ArrayList<>();
        int won = 0;
        try (ExecutorService apps = Executors.newFixedThreadPool(20)) {
            for (int n = 0; n < 20; n++) {
                String runId = java.util.UUID.randomUUID().toString();
                started.add(apps.submit(() -> {
                    together.await();
                    try {
                        runs.start(runId, 1042, "app-same-moment", "a-fingerprint", Runs.newOwner());
                        return true;
                    }
                    catch (org.springframework.dao.DuplicateKeyException another) {
                        // This request reads the row that won, as SameRequest does.
                        return false;
                    }
                }));
            }
            together.countDown();
            for (Future<Boolean> one : started) {
                won += one.get() ? 1 : 0;
            }
        }

        assertThat(won).isEqualTo(1);
        assertThat(JdbcClient.create(source).sql("SELECT count(*) FROM asst_run WHERE request_key = 'app-same-moment'")
            .query(Integer.class).single()).isEqualTo(1);
        assertThat(runs.byKey(1042, "app-same-moment")).isPresent();
    }
}
