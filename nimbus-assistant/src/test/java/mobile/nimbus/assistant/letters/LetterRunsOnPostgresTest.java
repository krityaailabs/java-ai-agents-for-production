package mobile.nimbus.assistant.letters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.zaxxer.hikari.HikariDataSource;
import mobile.nimbus.assistant.letters.LetterRuns.Claim;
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

/** "One run for one letter" is kept by the primary key, so it is tried on the database that runs in production. */
@Testcontainers
class LetterRunsOnPostgresTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    static LetterRuns runs;

    static HikariDataSource source;

    @BeforeAll
    static void theTablesOfTheAssistant() {
        // A pool, as the service has: a new connection for each of the 400 claims would use up the machine's local
        // ports when the tests run several times in a row (final pass, 2026-12-12).
        source = new HikariDataSource();
        source.setJdbcUrl(postgres.getJdbcUrl());
        source.setUsername(postgres.getUsername());
        source.setPassword(postgres.getPassword());
        source.setMaximumPoolSize(25);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        runs = new LetterRuns(JdbcClient.create(source), Duration.ofMinutes(2), Clock.systemUTC());
    }

    @AfterAll
    static void closeThePool() {
        source.close();
    }

    @Test
    void ofTwentyRequestsAtOnceForOneLetterExactlyOneRunsEveryTime() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (int n = 0; n < 20; n++) {
                String letter = "L-pg-" + n;
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Claim>> claims = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    claims.add(pool.submit(() -> {
                        go.await();
                        return runs.claim(letter, "same");
                    }));
                }
                go.countDown();
                int mine = 0;
                for (Future<Claim> claim : claims) {
                    if (claim.get() instanceof Claim.Mine) {
                        mine++;
                    }
                }
                assertThat(mine).as(letter).isEqualTo(1);
            }
        }
    }

    @Test
    void aClaimReadsBackAsItWasWrittenSoAFailedRunCanGiveItBack() {
        Claim.Mine mine = (Claim.Mine) runs.claim("L-pg-back", "same");
        runs.giveBack("L-pg-back", mine);

        assertThat(runs.claim("L-pg-back", "same")).isInstanceOf(Claim.Mine.class);
    }
}
