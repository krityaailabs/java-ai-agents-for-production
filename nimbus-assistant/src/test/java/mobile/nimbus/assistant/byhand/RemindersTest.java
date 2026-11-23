package mobile.nimbus.assistant.byhand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import mobile.nimbus.assistant.byhand.Reminders.Outcome;
import mobile.nimbus.assistant.byhand.Reminders.OverdueBill;
import org.junit.jupiter.api.Test;

/**
 * The reminder rules, tested with stand-ins for the model. No Spring, no HTTP, no recordings.
 * Each stand-in is a lambda, because ModelClient has one method.
 */
class RemindersTest {

    private static final OverdueBill UNPAID = new OverdueBill(90311, new BigDecimal("1249.62"),
            LocalDate.of(2026, 11, 5), "U");

    private static final OverdueBill DISPUTED = new OverdueBill(90217, new BigDecimal("2004.82"),
            LocalDate.of(2026, 10, 5), "D");

    private static Outcome write(ModelClient model, OverdueBill bill) {
        return new Reminders(model).write(bill);
    }

    @Test
    void aReminderThatStatesTheAmountIsReadyEvenWithAThousandsComma() {
        ModelClient model = (instructions, input) -> new Reply.Answer("Please pay INR 1,249.62 by 5 November.", 56,
                20);

        assertThat(write(model, UNPAID)).isInstanceOf(Outcome.Ready.class);
    }

    @Test
    void aPoliteReminderWithTheWrongAmountGoesToAPerson() {
        ModelClient model = (instructions, input) -> new Reply.Answer("Please pay INR 1,294.62 by 5 November.", 56,
                20);

        assertThat(write(model, UNPAID))
            .isEqualTo(new Outcome.NeedsAPerson(UNPAID, "the reply does not state 1249.62"));
    }

    @Test
    void aCallThatIsCutOffOrFailsGoesToAPersonAndNothingIsThrown() {
        ModelClient cutOff = (instructions, input) -> new Reply.CutOff("max_output_tokens", 16);
        ModelClient down = (instructions, input) -> new Reply.Failed(503, "upstream unavailable");

        assertThat(write(cutOff, UNPAID)).isEqualTo(new Outcome.NeedsAPerson(UNPAID, "cut off: max_output_tokens"));
        assertThat(write(down, UNPAID)).isEqualTo(new Outcome.NeedsAPerson(UNPAID, "failed: upstream unavailable"));
    }

    @Test
    void theModelIsToldTheFactsOfTheBillAndNothingElseAboutTheCustomer() {
        ModelClient model = mock(ModelClient.class);
        when(model.ask(anyString(), anyString())).thenReturn(new Reply.Answer("Please pay 1249.62 INR.", 56, 20));

        write(model, UNPAID);

        verify(model).ask(Reminders.INSTRUCTIONS, "Bill 90311: 1249.62 INR was due on 2026-11-05 and is unpaid.");
    }

    @Test
    void aDisputedBillNeverReachesTheModel() {
        var calls = new AtomicInteger();
        ModelClient model = (instructions, input) -> {
            calls.incrementAndGet();
            return new Reply.Answer("Please pay.", 0, 0);
        };

        assertThat(write(model, DISPUTED)).isInstanceOf(Outcome.Skipped.class);
        assertThat(calls).hasValue(0);
    }

    @Test
    void theLimitHoldsAndTheDeadlineSendsUnfinishedBillsToAPerson() throws InterruptedException {
        var open = new AtomicInteger();
        var mostOpen = new AtomicInteger();
        ModelClient slow = (instructions, input) -> {
            mostOpen.accumulateAndGet(open.incrementAndGet(), Math::max);
            try {
                Thread.sleep(300);
                return new Reply.Answer("Please pay 1249.62 INR.", 56, 20);
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return new Reply.Failed(0, "interrupted");
            }
            finally {
                open.decrementAndGet();
            }
        };
        List<OverdueBill> bills = new ArrayList<>(IntStream.range(0, 6).mapToObj(i -> UNPAID).toList());
        bills.add(DISPUTED);

        // Six unpaid bills, two at a time, 300 ms each, 450 ms allowed: two finish, four cannot.
        // The disputed bill at the end of the queue needs no call, so the deadline must not touch it.
        List<Outcome> outcomes = new Reminders(slow).bounded(bills, 2, Duration.ofMillis(450));

        assertThat(mostOpen).hasValue(2);
        assertThat(outcomes).filteredOn(Outcome.Ready.class::isInstance).hasSize(2);
        assertThat(outcomes.getLast()).isInstanceOf(Outcome.Skipped.class);
        assertThat(outcomes).filteredOn(Outcome.NeedsAPerson.class::isInstance)
            .hasSize(4)
            .allSatisfy(outcome -> assertThat(((Outcome.NeedsAPerson) outcome).why())
                .isEqualTo("not finished by the deadline"));
    }
}
