package mobile.nimbus.assistant.byhand;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Writes a payment reminder for each overdue bill: one model call per bill. */
public class Reminders {

    static final String INSTRUCTIONS = """
            You write payment reminders for Nimbus Mobile.
            Reply with one polite sentence that states the amount and the due date.""";

    public record OverdueBill(int billId, BigDecimal amount, LocalDate due, String status) {

        String facts() {
            return "Bill %d: %s INR was due on %s and is unpaid.".formatted(this.billId, this.amount, this.due);
        }
    }

    /** What happened to one bill. */
    public sealed interface Outcome permits Outcome.Ready, Outcome.NeedsAPerson, Outcome.Skipped {

        OverdueBill bill();

        /** A reminder that states the right amount and can go out. */
        record Ready(OverdueBill bill, String reminder) implements Outcome {
        }

        /** The model was asked and what came back cannot be sent. */
        record NeedsAPerson(OverdueBill bill, String why) implements Outcome {
        }

        /** The model was never asked. */
        record Skipped(OverdueBill bill, String why) implements Outcome {
        }
    }

    private final ModelClient client;

    public Reminders(ModelClient client) {
        this.client = client;
    }

    public Outcome write(OverdueBill bill) {
        if (!"U".equals(bill.status())) {
            return new Outcome.Skipped(bill, "status " + bill.status() + ", no reminder");
        }
        return switch (this.client.ask(INSTRUCTIONS, bill.facts())) {
            case Reply.Answer answer when statesTheAmount(answer.text(), bill) -> new Outcome.Ready(bill, answer.text());
            case Reply.Answer answer -> new Outcome.NeedsAPerson(bill, "the reply does not state " + bill.amount());
            case Reply.CutOff cutOff -> new Outcome.NeedsAPerson(bill, "cut off: " + cutOff.reason());
            case Reply.Refused refused -> new Outcome.NeedsAPerson(bill, "refused: " + refused.why());
            case Reply.Failed failed -> new Outcome.NeedsAPerson(bill, "failed: " + failed.message());
        };
    }

    /** A model may write 1,249.62 for 1249.62. Both state the amount. */
    static boolean statesTheAmount(String text, OverdueBill bill) {
        return text.replace(",", "").contains(bill.amount().toPlainString());
    }

    public List<Outcome> oneAtATime(List<OverdueBill> bills) {
        return bills.stream().map(this::write).toList();
    }

    /** One task per bill on the given executor. Closing the executor waits for every task. */
    public List<Outcome> allAtOnce(List<OverdueBill> bills, ExecutorService executor) {
        try (executor) {
            List<Future<Outcome>> futures = bills.stream().map(bill -> executor.submit(() -> write(bill))).toList();
            return futures.stream().map(Reminders::get).toList();
        }
    }

    /**
     * One virtual thread per bill, with two bounds. At most limit calls are open at once,
     * and nobody waits for the batch beyond the deadline: a call still running then is
     * interrupted and its bill goes to a person.
     */
    public List<Outcome> bounded(List<OverdueBill> bills, int limit, Duration deadline) throws InterruptedException {
        var permits = new Semaphore(limit);
        List<Callable<Outcome>> tasks = bills.stream().<Callable<Outcome>>map(bill -> () -> {
            if (!"U".equals(bill.status())) {
                return write(bill); // no model call, so no permit and no waiting
            }
            permits.acquire();
            try {
                return write(bill);
            }
            finally {
                permits.release();
            }
        }).toList();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Outcome>> futures = executor.invokeAll(tasks, deadline.toMillis(), TimeUnit.MILLISECONDS);
            var outcomes = new ArrayList<Outcome>();
            for (int i = 0; i < futures.size(); i++) {
                Future<Outcome> future = futures.get(i);
                outcomes.add(switch (future.state()) {
                    case SUCCESS -> future.resultNow();
                    case CANCELLED -> new Outcome.NeedsAPerson(bills.get(i), "not finished by the deadline");
                    case FAILED -> new Outcome.NeedsAPerson(bills.get(i), "threw: " + future.exceptionNow());
                    case RUNNING -> throw new IllegalStateException("invokeAll returned a running task");
                });
            }
            return outcomes;
        }
    }

    private static Outcome get(Future<Outcome> future) {
        try {
            return future.get();
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for a reminder", ex);
        }
        catch (ExecutionException ex) {
            throw new IllegalStateException("a reminder task threw, which write() is built not to do", ex.getCause());
        }
    }
}
