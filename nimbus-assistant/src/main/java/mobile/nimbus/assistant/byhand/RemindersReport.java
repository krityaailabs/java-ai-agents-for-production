package mobile.nimbus.assistant.byhand;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import mobile.nimbus.assistant.byhand.Reminders.Outcome;
import mobile.nimbus.assistant.byhand.Reminders.OverdueBill;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Runs the reminder batch one of three ways and reports what happened and how long it took. */
@Component
public class RemindersReport {

    private final JdkModelClient client;

    private final Optional<ReplayServer> replay;

    public RemindersReport(JdkModelClient client, Optional<ReplayServer> replay) {
        this.client = client;
        this.replay = replay;
    }

    /** @param how sequential, pool (four platform threads) or virtual (one virtual thread per bill) */
    public String run(String how) {
        List<OverdueBill> bills = overdueBills();
        var reminders = new Reminders(this.client);
        Supplier<List<Outcome>> work = switch (how) {
            case "sequential" -> () -> reminders.oneAtATime(bills);
            case "pool" -> () -> reminders.allAtOnce(bills, Executors.newFixedThreadPool(4));
            case "virtual" -> () -> reminders.allAtOnce(bills, Executors.newVirtualThreadPerTaskExecutor());
            default -> throw new IllegalArgumentException("how must be sequential, pool or virtual, not " + how);
        };
        long started = System.nanoTime();
        // In replay mode each call waits as long as the real call took when it was recorded.
        List<Outcome> outcomes = this.replay.map(server -> server.atRecordedSpeed(work)).orElseGet(work);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        return describe(how, outcomes, elapsedMs);
    }

    static String describe(String how, List<Outcome> outcomes, long elapsedMs) {
        var out = new StringBuilder();
        for (Outcome outcome : outcomes) {
            out.append(switch (outcome) {
                case Outcome.Ready ready -> "%d  READY    %s".formatted(ready.bill().billId(), ready.reminder());
                case Outcome.NeedsAPerson stuck -> "%d  PERSON   %s".formatted(stuck.bill().billId(), stuck.why());
                case Outcome.Skipped skipped -> "%d  SKIPPED  %s".formatted(skipped.bill().billId(), skipped.why());
            }).append('\n');
        }
        long ready = outcomes.stream().filter(Outcome.Ready.class::isInstance).count();
        long skipped = outcomes.stream().filter(Outcome.Skipped.class::isInstance).count();
        out.append("\n%s: %d bills, %d ready, %d for a person, %d skipped, in %,d ms\n".formatted(how, outcomes.size(),
                ready, outcomes.size() - ready - skipped, skipped, elapsedMs));
        return out.toString();
    }

    static List<OverdueBill> overdueBills() {
        try {
            String csv = new ClassPathResource("byhand/overdue-bills.csv").getContentAsString(StandardCharsets.UTF_8);
            return csv.lines()
                .filter(line -> !line.startsWith("#") && !line.startsWith("bill_id") && !line.isBlank())
                .map(line -> line.split(","))
                .map(cell -> new OverdueBill(Integer.parseInt(cell[0]), new BigDecimal(cell[1]),
                        LocalDate.parse(cell[2]), cell[3]))
                .toList();
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
