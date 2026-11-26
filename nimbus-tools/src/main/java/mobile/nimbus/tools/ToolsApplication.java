package mobile.nimbus.tools;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * The tools that more than one team's assistant needs, in a service of their own. It holds no
 * model and no conversation: it describes its tools to whoever asks, and runs them.
 */
@SpringBootApplication
public class ToolsApplication {

    public static void main(String[] args) {
        SpringApplication.run(ToolsApplication.class, args);
    }

    /** Every method of BillTools that carries @Tool is offered by the server. */
    @Bean
    ToolCallbackProvider billToolCallbacks(BillTools tools) {
        return MethodToolCallbackProvider.builder().toolObjects(tools).build();
    }

}
