package mobile.nimbus.lines;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Everything in this module that a service needs in order to ask about a line. A service
 * imports this one class, and sets the addresses in its own properties.
 */
@Configuration
@Import({ Provisioning.class, Customers.class })
public class LinesConfiguration {

}
