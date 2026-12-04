package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class DeadLettersTest extends WithBrokerAndDatabase {

    @Autowired
    DeadLetters dead;

    @Autowired
    AmqpAdmin admin;

    @BeforeEach
    void nothingLeftOver() {
        this.admin.purgeQueue("outage.lines.dead", false);
        this.jdbc.sql("DELETE FROM outage.dead_letter").update();
    }

    private int waiting() {
        return (int) this.admin.getQueueInfo("outage.lines.dead").getMessageCount();
    }

    private int rows(String state) {
        return count("SELECT count(*) FROM outage.dead_letter WHERE state = ?", state);
    }

    @Test
    void theLineNumberIsWhatTheEventBeginsWith() {
        assertThat(LineEvents.number("+915550000001 (second SIM of the same customer)")).isEqualTo("+915550000001");
        assertThat(LineEvents.number("+915550000001")).isEqualTo("+915550000001");
        assertThat(LineEvents.number("the second SIM of customer 1042")).isEqualTo("the second SIM of customer 1042");
    }

    @Test
    void drainingMovesDeadLettersIntoTheTableAndLeavesTheQueueEmpty() {
        publish("line down T-4117 #1 (drain test)");
        publish("line down T-4117 #2 (drain test)");
        await(() -> waiting() == 2);

        assertThat(this.dead.drain()).isEqualTo(2);

        assertThat(waiting()).isZero();
        assertThat(this.dead.summary()).singleElement().satisfies(group -> {
            assertThat(group.reason()).isEqualTo("rejected");
            assertThat(group.state()).isEqualTo("PARKED");
            assertThat(group.events()).isEqualTo(2);
            assertThat(group.example()).isEqualTo("line down T-4117 #1 (drain test)");
        });
    }

    @Test
    void aDeadLetterDrainedAgainAfterADrainThatDiedIsStillOneDeathAndCanBeSentBack() {
        // As if a drain had written the row and died before it acknowledged: the message is still in the queue.
        publish("line down T-4117 #4 (drain test)");
        await(() -> waiting() == 1);
        this.dead.drain();
        publish("line down T-4117 #4 (drain test)");
        await(() -> waiting() == 1);
        this.dead.drain();

        assertThat(count("SELECT deaths FROM outage.dead_letter")).isEqualTo(1);
        assertThat(this.dead.replay("rejected")).isEqualTo(1);
    }

    @Test
    void anEventThatIsSentBackAndDiesAgainIsNotSentBackASecondTime() {
        publish("line down T-4117 #3 (drain test)");
        await(() -> waiting() == 1);
        this.dead.drain();

        assertThat(this.dead.replay("rejected")).isEqualTo(1);
        assertThat(rows("REPLAYED")).isEqualTo(1);
        await(() -> waiting() == 1);
        this.dead.drain();

        assertThat(count("SELECT deaths FROM outage.dead_letter")).isEqualTo(2);
        assertThat(rows("PARKED")).isEqualTo(1);
        assertThat(this.dead.replay("rejected")).isZero();
    }

    @Test
    void aDeadLetterWhoseRowCannotBeWrittenIsGivenBackToTheQueue() {
        publish("line down T-4117 #5 (drain test)");
        await(() -> waiting() == 1);
        this.jdbc.sql("ALTER TABLE outage.dead_letter RENAME TO dead_letter_away").update();
        try {
            assertThatThrownBy(() -> this.dead.drain()).isNotNull();
        }
        finally {
            this.jdbc.sql("ALTER TABLE outage.dead_letter_away RENAME TO dead_letter").update();
        }

        await(() -> waiting() == 1);
        assertThat(this.dead.drain()).isEqualTo(1);
    }

    @Test
    void twoReplaysAtTheSameMomentSendEveryDeadLetterOnce() throws Exception {
        for (int n = 1; n <= 20; n++) {
            this.jdbc.sql("INSERT INTO outage.dead_letter (body_hash, body, reason) VALUES (?, ?, 'rejected')")
                .param("twice-" + n)
                .param("line down T-4117 #" + n + " (replay test)")
                .update();
        }
        var go = new CountDownLatch(1);
        Future<Integer> one;
        Future<Integer> two;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            one = threads.submit(() -> {
                go.await();
                return this.dead.replay("rejected");
            });
            two = threads.submit(() -> {
                go.await();
                return this.dead.replay("rejected");
            });
            go.countDown();
        }

        assertThat(one.get() + two.get()).isEqualTo(20);
        // Each one is not JSON, so it dies again: twenty dead letters, not more.
        await(() -> waiting() == 20);
        Thread.sleep(1000);
        assertThat(waiting()).isEqualTo(20);
    }

    @Test
    void anEventThatCanBeActedOnAfterARepairIsATextMessageAfterItIsSentBack() {
        // As if it had died before the worker learnt to read such a line number.
        this.jdbc.sql("INSERT INTO outage.dead_letter (body_hash, body, reason) VALUES ('h1', ?, 'delivery_limit')")
            .param(down("d1-1", "+915550000201 (second SIM of the same customer)", "T-4117"))
            .update();

        assertThat(this.dead.replay("delivery_limit")).isEqualTo(1);

        await(() -> count("SELECT count(*) FROM outage.sms_out WHERE line = '+915550000201'") == 1);
        assertThat(waiting()).isZero();
    }
}
