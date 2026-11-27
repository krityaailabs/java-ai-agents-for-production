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

import mobile.nimbus.assistant.credit.Credits.Credit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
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

    @BeforeAll
    static void theTablesOfTheAssistant() {
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        var schema = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));
        schema.execute(source);
        // A second start of the service runs the same file again. Nothing in it may fail then.
        schema.execute(source);
        credits = new Credits(JdbcClient.create(source), Duration.ofHours(72));
    }

    @Test
    void whenTwoAdvisersDecideAtTheSameMomentExactlyOneOfThemDecides() throws Exception {
        try (ExecutorService advisers = Executors.newFixedThreadPool(2)) {
            for (int n = 0; n < 40; n++) {
                String reference = "decide-" + n;
                credits.park(CreditsTest.parked(reference, 1042));
                var together = new CountDownLatch(1);
                List<Future<Boolean>> both = new ArrayList<>();
                for (String adviser : List.of("asha.k", "ravi.m")) {
                    both.add(advisers.submit(() -> {
                        together.await();
                        return credits.decide(reference, adviser.equals("asha.k"), adviser, "Decided by " + adviser, Instant.now());
                    }));
                }
                together.countDown();
                boolean first = both.get(0).get();
                boolean second = both.get(1).get();

                assertThat(first ^ second).as(reference).isTrue();
                Credit one = credits.find(reference).orElseThrow();
                assertThat(one.decidedBy()).isEqualTo(first ? "asha.k" : "ravi.m");
                assertThat(one.status()).isEqualTo(first ? Credits.APPROVED : Credits.REJECTED);
            }
        }
    }

    @Test
    void anAnswerIsWrittenDownOnceWhenTwoCallersBringOne() throws Exception {
        try (ExecutorService callers = Executors.newFixedThreadPool(2)) {
            for (int n = 0; n < 40; n++) {
                String reference = "answer-" + n;
                credits.park(CreditsTest.parked(reference, 1042));
                credits.decide(reference, false, "asha.k", "The pack was used.", Instant.now());
                var together = new CountDownLatch(1);
                List<Future<Boolean>> both = new ArrayList<>();
                for (String answer : List.of("the first answer", "the second answer")) {
                    both.add(callers.submit(() -> {
                        together.await();
                        return credits.answered(reference, answer, Instant.now());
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
                credits.park(CreditsTest.parked(reference, 1042));
                Instant since = credits.find(reference).orElseThrow().since();
                // One of the two is a hair before the limit, the other a hair after: both statements are true for their caller.
                Instant justInTime = since.plus(Duration.ofHours(72)).minusMillis(1);
                Instant justTooLate = since.plus(Duration.ofHours(72)).plusMillis(1);
                var together = new CountDownLatch(1);
                Future<Boolean> decided = callers.submit(() -> {
                    together.await();
                    return credits.decide(reference, true, "asha.k", null, justInTime);
                });
                Future<Integer> expired = callers.submit(() -> {
                    together.await();
                    return credits.expire(justTooLate);
                });
                together.countDown();

                String status = decided.get() ? Credits.APPROVED : Credits.EXPIRED;
                expired.get();
                assertThat(credits.find(reference).orElseThrow().status()).as(reference).isEqualTo(status);
            }
        }
    }

}
