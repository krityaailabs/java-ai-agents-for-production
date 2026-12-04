package mobile.nimbus.outage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;

class PatienceTest {

    private final AtomicInteger attempts = new AtomicInteger();

    @Test
    void aDatabaseThatIsAwayForAMomentIsWaitedOut() {
        var patience = LineEventListener.patience(5, Duration.ofMillis(10), Duration.ofMillis(50));

        patience.executeRunnable(() -> {
            if (this.attempts.incrementAndGet() < 3) {
                throw new CannotCreateTransactionException("the database is not there");
            }
        });

        assertThat(this.attempts).hasValue(3);
    }

    @Test
    void anEventThatCannotFitIsNotAskedAgainHere() {
        var patience = LineEventListener.patience(5, Duration.ofMillis(10), Duration.ofMillis(50));

        assertThatThrownBy(() -> patience.executeRunnable(() -> {
            this.attempts.incrementAndGet();
            throw new DataIntegrityViolationException("value too long for type character varying(15)");
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(this.attempts).hasValue(1);
    }

    @Test
    void aDatabaseThatStaysAwayIsGivenBackToTheBrokerAfterTheLastAttempt() {
        var patience = LineEventListener.patience(5, Duration.ofMillis(10), Duration.ofMillis(50));

        assertThatThrownBy(() -> patience.executeRunnable(() -> {
            this.attempts.incrementAndGet();
            throw new CannotCreateTransactionException("the database is not there");
        })).isInstanceOf(CannotCreateTransactionException.class);

        assertThat(this.attempts).hasValue(5);
    }
}
