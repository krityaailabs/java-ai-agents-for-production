package mobile.nimbus.lines;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Everything in this package that a service needs in order to ask about a line. A service
 * imports this one class, sets the addresses in its own properties, and asks for a Lines.
 */
@Configuration
@Import({ Provisioning.class, Customers.class })
public class LinesConfiguration {

    @Bean
    Lines lines(Customers customers, Provisioning provisioning, JdbcClient oldDatabase,
            @Value("${nimbus.lines.remember}") Duration remember,
            @Value("${nimbus.lines.deadline}") Duration deadline) {
        Clock clock = Clock.systemUTC();
        return new RememberedLines(new LegacyLines(customers, provisioning, new LineEvents(oldDatabase), clock, deadline), remember, clock);
    }

}
