package mobile.nimbus.tools;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The tools that more than one team's assistant needs, in a service of their own. It holds no
 * model and no conversation: it describes its tools to whoever asks, and runs them.
 */
@SpringBootApplication
public class ToolsApplication {

    public static void main(String[] args) {
        SpringApplication.run(ToolsApplication.class, args);
    }

}
