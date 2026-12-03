package mobile.nimbus.lines;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import mobile.nimbus.lines.Customers.Customer;
import mobile.nimbus.lines.Line.Reason;
import mobile.nimbus.lines.Line.State;
import mobile.nimbus.lines.LineEvents.Event;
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

    private final LineEvents events;

    private final InstantSource clock;

    private final Duration deadline;

    /** Each question runs on a virtual thread of its own, so that the caller can stop waiting at the deadline. */
    private static final ExecutorService ASKING = Executors.newVirtualThreadPerTaskExecutor();

    LegacyLines(Customers customers, Provisioning provisioning, LineEvents events, InstantSource clock, Duration deadline) {
        this.customers = customers;
        this.provisioning = provisioning;
        this.events = events;
        this.clock = clock;
        this.deadline = deadline;
    }

    @Override
    public LineAnswer of(int customerId, Duration callerWaits) {
        // One deadline for everything that one question asks of the old systems, one after the other. Each client
        // has limits of its own as well, and their sum is longer than this. A caller can rely on this one alone,
        // and a caller that says it waits less gets its own wait instead.
        Duration wait = callerWaits != null && callerWaits.compareTo(this.deadline) < 0 ? callerWaits : this.deadline;
        if (!wait.isPositive()) {
            log.warn("LINES not asked: customer {}, the caller has no time left to wait", customerId);
            return new Unavailable();
        }
        // What is sure before the database is asked: a barred line, without its reason yet. See barred().
        AtomicReference<Known> withoutReason = new AtomicReference<>();
        Future<LineAnswer> asked = ASKING.submit(() -> ask(customerId, withoutReason));
        try {
            return asked.get(wait.toNanos(), TimeUnit.NANOSECONDS);
        }
        catch (TimeoutException late) {
            asked.cancel(true);
            Known barred = withoutReason.get();
            if (barred != null) {
                // The network answered in time and the reason did not. The reason is an extra: the line is still barred.
                log.warn("LINES no reason: customer {}, the event log did not answer within the deadline of {}", customerId, wait);
                return barred;
            }
            log.warn("LINES silent: customer {}, no answer within the deadline of {}", customerId, wait);
            return new Unavailable();
        }
        catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            return whatThatMeans(customerId, cause instanceof RuntimeException failure ? failure : new IllegalStateException(cause));
        }
        catch (InterruptedException stopped) {
            asked.cancel(true);
            Thread.currentThread().interrupt();
            log.warn("LINES stopped: customer {}, the caller stopped waiting", customerId);
            return new Unavailable();
        }
    }

    /**
     * The error mapping: what a failure of an old system is in our words. The cause goes to our
     * log, with a word at the front that an alarm can be set on. The caller gets one of two answers.
     */
    private static LineAnswer whatThatMeans(int customerId, RuntimeException failure) {
        if (failure instanceof SoapFaultClientException fault) {
            String theirs = String.valueOf(fault.getFaultStringOrReason());
            if (theirs.startsWith("PRV-503") || theirs.startsWith("PRV-429")) {
                // The faults that the platform's own text calls temporary. PRV-429 came with the next release.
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

    private LineAnswer ask(int customerId, AtomicReference<Known> withoutReason) {
        Optional<Customer> known = this.customers.byId(customerId);
        if (known.isEmpty()) {
            return new NoSuchCustomer();
        }
        Customer customer = known.get();
        String numberEnding = customer.msisdn().substring(customer.msisdn().length() - 4);
        if (customer.stat().equals("C")) {
            // A closed account has no line. The network is not asked: it still answers for such a number.
            return new Known(Line.of(numberEnding, State.CLOSED), this.clock.instant());
        }
        if (!customer.stat().equals("A") && !customer.stat().equals("S")) {
            throw new IllegalStateException("The customer service has a status letter that nobody has explained: " + customer.stat());
        }
        // Only a number that the customer service gave us is sent to the network: it answers for any number at all.
        State state = state(this.provisioning.lineStatus(customer.msisdn()));
        // When the network answered. For a barred line the database is asked after this, and the answer keeps this time.
        Instant answered = this.clock.instant();
        boolean networkSaysBarred = state == State.BARRED;
        boolean serviceSaysBarred = customer.stat().equals("S");
        if (networkSaysBarred != serviceSaysBarred) {
            // The two systems are kept in step by a nightly job. Between two runs they can disagree.
            log.warn("LINES customer {}: the customer service says {} and the network says {}. The network's answer is passed on.",
                    customerId, customer.stat(), state);
        }
        if (state != State.BARRED) {
            return new Known(Line.of(numberEnding, state), answered);
        }
        withoutReason.set(new Known(new Line(numberEnding, State.BARRED, Reason.NOT_KNOWN, null), answered));
        return new Known(barred(customerId, customer.msisdn(), numberEnding), answered);
    }

    /**
     * A barred line with its reason. The reason is an extra: the customer is told that the line is
     * barred whether or not the database can say why, so nothing that goes wrong in here is a failure
     * of the whole answer. Nor is a database that is slow: at the deadline the caller gets the line
     * without its reason (see of).
     */
    private Line barred(int customerId, String msisdn, String numberEnding) {
        Optional<Event> last;
        try {
            last = this.events.last(msisdn);
        }
        catch (RuntimeException failure) {
            log.warn("LINES no reason: customer {}, the event log could not be read: {}", customerId, failure.toString());
            return new Line(numberEnding, State.BARRED, Reason.NOT_KNOWN, null);
        }
        if (last.isEmpty() || !last.get().evtCd().equals("BR")) {
            // Barred on the network, and the log's newest entry is not a bar. The nightly job has not run yet, or it missed one.
            log.warn("LINES no reason: customer {}, the network says barred and the event log has no bar as its newest entry", customerId);
            return new Line(numberEnding, State.BARRED, Reason.NOT_KNOWN, null);
        }
        Reason reason = reason(last.get().rsnCd());
        if (reason == Reason.NOT_KNOWN) {
            log.error("LINES unexplained: customer {}, the event log has a reason code that nobody has explained: {}", customerId,
                    last.get().rsnCd());
        }
        // The log's times have no zone. Its job runs on the platform's clock, which is set to India time, so the date
        // is a day in India, which is our customers' day too. If the job ever moves, this line is wrong.
        // The day comes out with a reason that the customer may hear, and with no other.
        boolean maySayWhen = reason == Reason.UNPAID_BILL || reason == Reason.REPORTED_LOST || reason == Reason.OWN_REQUEST;
        return new Line(numberEnding, State.BARRED, reason, maySayWhen ? last.get().evtTs().toLocalDate() : null);
    }

    /** The database's two letters for why a line was barred, in our words. FR is a fraud case: an assistant says nothing about it. */
    private static Reason reason(String rsnCd) {
        return switch (String.valueOf(rsnCd)) {
            case "NP" -> Reason.UNPAID_BILL;
            case "LS" -> Reason.REPORTED_LOST;
            case "CR" -> Reason.OWN_REQUEST;
            case "FR" -> Reason.ASK_AN_ADVISER;
            default -> Reason.NOT_KNOWN;
        };
    }

    /** The network's word for a line, in ours. A word that nobody has explained is not guessed at. */
    private static State state(String lineStatus) {
        return switch (lineStatus) {
            case "ACTIVE" -> State.WORKING;
            // SUSPENDED is the next release's word for a barred line: its probe showed it, and its owners confirmed it.
            case "BARRED", "SUSPENDED" -> State.BARRED;
            default -> throw new IllegalStateException("The network has a word for a line that nobody has explained: " + lineStatus);
        };
    }

}
