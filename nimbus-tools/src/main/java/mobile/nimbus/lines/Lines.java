package mobile.nimbus.lines;

import java.util.Optional;

/**
 * What the rest of this service may ask about a customer's line. This interface and the record
 * it returns are the only public types of the package besides its configuration. The classes
 * that talk to the old systems are not public, so nothing outside can learn their words.
 */
public interface Lines {

    /** The customer's line. Empty when there is no such customer. */
    Optional<Line> of(int customerId);

}
