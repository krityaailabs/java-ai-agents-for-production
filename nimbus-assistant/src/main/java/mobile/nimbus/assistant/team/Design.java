package mobile.nimbus.assistant.team;

import java.util.List;

/**
 * One way of answering a customer who may ask about their own bills, about our rules, or about
 * both in one question. Every design of this section is one of these, so that the same
 * questions can be put to each of them and the answers compared.
 */
public interface Design {

    /** The name by which a request and a report choose this design. */
    String name();

    Reply answer(int customerId, String question);

    /**
     * What one question came to.
     *
     * @param answer what the customer is told
     * @param ended why the design stopped, in its own words; a router names the route it chose (BILLS, RULES, BOTH
     *        or NOBODY), not how a specialist's run ended; a design on a framework writes ANSWERED whenever the
     *        framework returned, which says nothing about how its run ended
     * @param hops who was asked what on the way, in order; for the people who run the service, not for the customer
     */
    record Reply(String answer, String ended, List<String> hops) {
    }

}
