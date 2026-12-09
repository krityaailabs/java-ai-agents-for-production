package mobile.nimbus.integration;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The operations team's integration service. Its Camel routes move customers' letters to the teams
 * that answer them. With the profile window, it runs one batch window instead, and ends.
 */
@SpringBootApplication
public class IntegrationApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(IntegrationApplication.class, args);
        if (context.getEnvironment().matchesProfiles("window")) {
            // The exit code says how the window ended: 0 when the job completed.
            System.exit(SpringApplication.exit(context));
        }
    }
}
