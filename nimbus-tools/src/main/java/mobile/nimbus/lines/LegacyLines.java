package mobile.nimbus.lines;

import java.util.Optional;

import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineAnswer.Busy;
import mobile.nimbus.lines.LineAnswer.Known;
import mobile.nimbus.lines.LineAnswer.NoSuchCustomer;
import mobile.nimbus.lines.LineAnswer.Unavailable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.soap.client.SoapFaultClientException;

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
    public LineAnswer of(int customerId) {
        try {
            return ask(customerId);
        }
        catch (RuntimeException failure) {
            return whatThatMeans(customerId, failure);
        }
    }

    /**
     * The error mapping: what a failure of an old system is in our words. The cause goes to our
     * log, with a word at the front that an alarm can be set on. The caller gets one of two answers.
     */
    private static LineAnswer whatThatMeans(int customerId, RuntimeException failure) {
        if (failure instanceof SoapFaultClientException fault) {
            String theirs = String.valueOf(fault.getFaultStringOrReason());
            if (theirs.startsWith("PRV-503")) {
                // The one fault that the platform's own text calls temporary.
                log.warn("LINES busy: customer {}, the network answered {}", customerId, theirs);
                return new Busy();
            }
            // SOAP 1.1 says whose fault a fault is. Client, or a subcode such as Client.Authentication: our request was
            // wrong, a bug of ours. Server: the platform
            // failed, with a code that we have never seen. Somebody has to look either way, not the same somebody.
            String whose = fault.getFaultCode().getLocalPart();
            if (whose.startsWith("Client")) {
                log.error("LINES refused: customer {}, the network answered {} {}", customerId, whose, theirs);
            }
            else {
                log.error("LINES failed: customer {}, the network answered {} {}", customerId, whose, theirs);
            }
            return new Unavailable();
        }
        if (failure instanceof RestClientResponseException refused) {
            // The customer service answered, with an error status of its own.
            log.error("LINES refused: customer {}, the customer service answered {}", customerId, refused.getStatusCode());
            return new Unavailable();
        }
        if (failure instanceof WebServiceIOException || failure instanceof ResourceAccessException) {
            // Nothing came back: the time ran out, or nobody is at the address. The library's own message can be
            // empty, so the deepest cause is what goes into the log.
            log.warn("LINES silent: customer {}, {}", customerId, NestedExceptionUtils.getMostSpecificCause(failure).toString());
            return new Unavailable();
        }
        // Something came back and it was not what we know: another status, a page of HTML, a new word, or a bug of ours.
        log.error("LINES unreadable: customer {}", customerId, failure);
        return new Unavailable();
    }

    private LineAnswer ask(int customerId) {
        Optional<Customer> known = this.customers.byId(customerId);
        if (known.isEmpty()) {
            return new NoSuchCustomer();
        }
        Customer customer = known.get();
        String numberEnding = customer.msisdn().substring(customer.msisdn().length() - 4);
        if (customer.stat().equals("C")) {
            // A closed account has no line. The network is not asked: it still answers for such a number.
            return new Known(new Line(numberEnding, State.CLOSED));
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
        return new Known(new Line(numberEnding, state));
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
