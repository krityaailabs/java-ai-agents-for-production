package mobile.nimbus.lines;

/**
 * What the rest of this service may ask about a customer's line. This interface and the types
 * it returns are the only public types of the package besides its configuration. The classes
 * that talk to the old systems are not public, so nothing outside can learn their words.
 */
public interface Lines {

    /** Asks about the customer's line. It always answers, and never throws: a failure of an old system is an answer too. */
    LineAnswer of(int customerId);

}
