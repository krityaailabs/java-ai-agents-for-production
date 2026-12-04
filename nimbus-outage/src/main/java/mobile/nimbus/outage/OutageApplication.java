package mobile.nimbus.outage;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The outage response worker. Nobody sends it a request: it is started by messages from the
 * network team's feed, and it has to cope with however many arrive.
 */
@SpringBootApplication
public class OutageApplication {

    public static void main(String[] args) {
        SpringApplication.run(OutageApplication.class, args);
    }
}
