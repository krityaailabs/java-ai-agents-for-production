package mobile.nimbus.lines;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Everything in this package that a service needs in order to ask about a line. A service
 * imports this one class, sets the addresses in its own properties, and asks for a Lines.
 */
@Configuration
@Import({ Provisioning.class, Customers.class })
public class LinesConfiguration {

    @Bean
    Lines lines(Customers customers, Provisioning provisioning) {
        return new LegacyLines(customers, provisioning);
    }

}
