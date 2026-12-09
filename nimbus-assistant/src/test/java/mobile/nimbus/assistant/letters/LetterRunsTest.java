package mobile.nimbus.assistant.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import mobile.nimbus.assistant.letters.LetterRuns.Claim;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** One draft for one letter. Each test has a database of its own, in memory. */
class LetterRunsTest {

    static final Draft DRAFT = new Draft("L-01", 1042, "ANSWERED", "Your bill is unpaid.", 2, 1, 1800, false);

    final JdbcClient jdbc = JdbcClient.create(fresh());

    final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-30T10:00:00Z"));

    final LetterRuns runs = new LetterRuns(this.jdbc, Duration.ofMinutes(2), new Clock() {
        @Override
        public Instant instant() {
            return LetterRunsTest.this.now.get();
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    });

    static DriverManagerDataSource fresh() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        return source;
    }

    @Test
    void theFirstRequestRunsAndASecondOneMeanwhileIsToldToWait() {
        assertThat(this.runs.claim("L-01", "same")).isInstanceOf(Claim.Mine.class);
        assertThat(this.runs.claim("L-01", "same")).isInstanceOf(Claim.Running.class);
    }

    @Test
    void aRequestAfterTheDraftWasWrittenGetsThatDraftMarkedAsARepeat() {
        Claim.Mine mine = (Claim.Mine) this.runs.claim("L-01", "same");
        this.runs.written(DRAFT, mine);

        Claim again = this.runs.claim("L-01", "same");

        assertThat(again).isEqualTo(new Claim.Written(DRAFT.again()));
        assertThat(((Claim.Written) again).draft().repeat()).isTrue();
    }

    @Test
    void aFailedRunGivesTheLetterBackForTheNextRequest() {
        Claim.Mine mine = (Claim.Mine) this.runs.claim("L-01", "same");
        this.runs.giveBack("L-01", mine);

        assertThat(this.runs.claim("L-01", "same")).isInstanceOf(Claim.Mine.class);
    }

    @Test
    void aClaimOlderThanTheLimitIsTakenOverAndTheOldClaimCannotGiveItBack() {
        Claim.Mine old = (Claim.Mine) this.runs.claim("L-01", "same");
        this.now.set(this.now.get().plus(Duration.ofMinutes(3)));

        assertThat(this.runs.claim("L-01", "same")).isInstanceOf(Claim.Mine.class);
        this.runs.giveBack("L-01", old);

        assertThat(this.runs.claim("L-01", "same")).isInstanceOf(Claim.Running.class);
    }

    @Test
    void aClaimThatWasTakenOverCannotWriteItsDraft() {
        Claim.Mine old = (Claim.Mine) this.runs.claim("L-01", "same");
        this.now.set(this.now.get().plus(Duration.ofMinutes(3)));
        Claim.Mine current = (Claim.Mine) this.runs.claim("L-01", "same");

        assertThat(this.runs.written(new Draft("L-01", 1042, "ANSWERED", "The old run's answer.", 2, 1, 200_000, false), old)).isFalse();
        assertThat(this.runs.claim("L-01", "same")).isInstanceOf(Claim.Running.class);

        assertThat(this.runs.written(DRAFT, current)).isTrue();
        assertThat(this.runs.claim("L-01", "same")).isEqualTo(new Claim.Written(DRAFT.again()));
    }

    @Test
    void aRequestThatFindsTheLetterBeingDraftedWaitsForTheDraft() throws Exception {
        LetterRuns live = new LetterRuns(this.jdbc, Duration.ofMinutes(2), Clock.systemUTC());
        Claim.Mine first = (Claim.Mine) live.claim("L-02", "same");
        Draft written = new Draft("L-02", 1042, "ANSWERED", "Paid.", 2, 1, 300, false);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Claim> second = pool.submit(() -> live.claimOrWait("L-02", "same", Duration.ofSeconds(5)));
            Thread.sleep(500);
            assertThat(second.isDone()).isFalse();

            live.written(written, first);

            assertThat(second.get()).isEqualTo(new Claim.Written(written.again()));
        }
    }

    @Test
    void aRequestThatWaitedDoesNotRunTheAgentWhenTheClaimIsGivenBack() throws Exception {
        LetterRuns live = new LetterRuns(this.jdbc, Duration.ofMinutes(2), Clock.systemUTC());
        Claim.Mine first = (Claim.Mine) live.claim("L-04", "same");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Claim> second = pool.submit(() -> live.claimOrWait("L-04", "same", Duration.ofSeconds(20)));
            Thread.sleep(200);
            live.giveBack("L-04", first);

            // Busy at once, not after the twenty seconds: nobody is drafting the letter any more.
            assertThat(second.get(5, TimeUnit.SECONDS)).isInstanceOf(Claim.Running.class);
        }
        // The next request after that one claims the letter and runs.
        assertThat(live.claim("L-04", "same")).isInstanceOf(Claim.Mine.class);
    }

    @Test
    void aRequestThatWaitedLongEnoughIsToldThatTheLetterIsBusy() throws Exception {
        LetterRuns live = new LetterRuns(this.jdbc, Duration.ofMinutes(2), Clock.systemUTC());
        live.claim("L-03", "same");

        assertThat(live.claimOrWait("L-03", "same", Duration.ofMillis(600))).isInstanceOf(Claim.Running.class);
    }

    @Test
    void ofTwentyRequestsAtOnceForOneLetterExactlyOneRuns() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Claim>> claims = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (int i = 0; i < 20; i++) {
                claims.add(pool.submit(() -> {
                    go.await();
                    return this.runs.claim("L-01", "same");
                }));
            }
            go.countDown();
            int mine = 0;
            for (Future<Claim> claim : claims) {
                if (claim.get() instanceof Claim.Mine) {
                    mine++;
                }
            }
            assertThat(mine).isEqualTo(1);
        }
    }

    @Test
    void ofTwentyRequestsAtOnceForAnOldClaimExactlyOneTakesItOver() throws Exception {
        this.runs.claim("L-01", "same");
        this.now.set(this.now.get().plus(Duration.ofMinutes(3)));
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Claim>> claims = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (int i = 0; i < 20; i++) {
                claims.add(pool.submit(() -> {
                    go.await();
                    return this.runs.claim("L-01", "same");
                }));
            }
            go.countDown();
            int mine = 0;
            for (Future<Claim> claim : claims) {
                if (claim.get() instanceof Claim.Mine) {
                    mine++;
                }
            }
            assertThat(mine).isEqualTo(1);
        }
    }
}
