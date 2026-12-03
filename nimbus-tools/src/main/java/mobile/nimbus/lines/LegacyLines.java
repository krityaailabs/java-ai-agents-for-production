package mobile.nimbus.lines;

import java.util.Optional;

import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Line.State;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The translation. It asks the old systems in their words and answers in ours. Every decision
 * about what a letter or a word of theirs means is in this class, and in no other.
 */
class LegacyLines implements Lines {

    private static final Logger log = LoggerFactory.getLogger(LegacyLines.class);

    private final Customers customers;

    private final Provisioning provisioning;

    LegacyLines(Customers customers, Provisioning provisioning) {
        this.customers = customers;
        this.provisioning = provisioning;
    }

    @Override
    public Optional<Line> of(int customerId) {
        Optional<Customer> known = this.customers.byId(customerId);
        if (known.isEmpty()) {
            return Optional.empty();
        }
        Customer customer = known.get();
        String numberEnding = customer.msisdn().substring(customer.msisdn().length() - 4);
        if (customer.stat().equals("C")) {
            // A closed account has no line. The network is not asked: it still answers for such a number.
            return Optional.of(new Line(numberEnding, State.CLOSED));
        }
        if (!customer.stat().equals("A") && !customer.stat().equals("S")) {
            throw new IllegalStateException("The customer service has a status letter that nobody has explained: " + customer.stat());
        }
        // Only a number that the customer service gave us is sent to the network: it answers for any number at all.
        State state = state(this.provisioning.lineStatus(customer.msisdn()));
        boolean networkSaysBarred = state == State.BARRED;
        boolean serviceSaysBarred = customer.stat().equals("S");
        if (networkSaysBarred != serviceSaysBarred) {
            // The two systems are kept in step by a nightly job. Between two runs they can disagree.
            log.warn("LINES customer {}: the customer service says {} and the network says {}. The network's answer is passed on.",
                    customerId, customer.stat(), state);
        }
        return Optional.of(new Line(numberEnding, state));
    }

    /** The network's word for a line, in ours. A word that nobody has explained is not guessed at. */
    private static State state(String lineStatus) {
        return switch (lineStatus) {
            case "ACTIVE" -> State.WORKING;
            case "BARRED" -> State.BARRED;
            default -> throw new IllegalStateException("The network has a word for a line that nobody has explained: " + lineStatus);
        };
    }

}
