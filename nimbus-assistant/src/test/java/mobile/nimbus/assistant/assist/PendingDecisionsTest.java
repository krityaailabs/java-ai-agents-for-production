package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import mobile.nimbus.assistant.assist.PendingDecisions.Waiting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

/** "Once" is decided by the database: of all the requests that arrive together, one gets the row. */
class PendingDecisionsTest {

    private final EmbeddedDatabase database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
        .generateUniqueName(true)
        .addScript("classpath:schema.sql")
        .build();

    private final PendingDecisions pending = new PendingDecisions(JdbcClient.create(this.database));

    @AfterEach
    void close() {
        this.database.shutdown();
    }

    @Test
    void ofTwentyRequestsAtTheSameMomentExactlyOneGetsToCarryTheDecisionOut() throws Exception {
        String id = this.pending.park("a-conversation", 100, 10);
        var start = new CountDownLatch(1);
        var claims = new ArrayList<Future<Boolean>>();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                claims.add(executor.submit(() -> {
                    start.await();
                    return this.pending.claim(id, true);
                }));
            }
            start.countDown();
            int winners = 0;
            for (Future<Boolean> claim : claims) {
                winners += claim.get() ? 1 : 0;
            }
            assertThat(winners).isEqualTo(1);
        }
        assertThat(this.pending.find(id)).map(Waiting::status).contains(PendingDecisions.RUNNING);
    }

    @Test
    void theAnswerThatWasGivenIsKeptWithTheRow() {
        String id = this.pending.park("a-conversation", 100, 10);
        this.pending.claim(id, true);

        this.pending.done(id, "{\"answer\":\"paid\"}");

        Waiting row = this.pending.find(id).orElseThrow();
        assertThat(row.status()).isEqualTo(PendingDecisions.DONE);
        assertThat(row.outcome()).isEqualTo("{\"answer\":\"paid\"}");
        assertThat(this.pending.claim(id, true)).isFalse();
    }

    @Test
    void aDecisionThatBrokeOffCannotBeClaimedAgain() {
        String id = this.pending.park("a-conversation", 100, 10);
        this.pending.claim(id, true);

        this.pending.failed(id);

        assertThat(this.pending.claim(id, true)).isFalse();
        assertThat(this.pending.find(id)).map(Waiting::status).contains(PendingDecisions.FAILED);
    }

    @Test
    void aConversationIsOpenUntilItsProposalIsSettled() {
        String id = this.pending.park("a-conversation", 100, 10);
        assertThat(this.pending.openIn("a-conversation")).contains(id);
        assertThat(this.pending.openIn("another-conversation")).isEmpty();

        this.pending.claim(id, true);
        assertThat(this.pending.openIn("a-conversation")).contains(id);

        this.pending.done(id, "{}");
        assertThat(this.pending.openIn("a-conversation")).isEmpty();
    }

    @Test
    void aDecisionThatHasBeenRunningTooLongIsGivenUpAsFailed() {
        String id = this.pending.park("a-conversation", 100, 10);
        this.pending.claim(id, true);

        assertThat(this.pending.failStale(Instant.now().minusSeconds(300))).isZero();
        assertThat(this.pending.failStale(Instant.now().plusSeconds(1))).isEqualTo(1);

        assertThat(this.pending.find(id)).map(Waiting::status).contains(PendingDecisions.FAILED);
    }

    @Test
    void anIdThatWasNeverIssuedCanBeNeitherFoundNorClaimed() {
        assertThat(this.pending.claim("no-such-id", true)).isFalse();
        assertThat(this.pending.find("no-such-id")).isEmpty();
    }
}
