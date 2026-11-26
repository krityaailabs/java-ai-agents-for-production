package mobile.nimbus.assistant.loop;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * With nimbus.loop.tools=remote the self-service assistant takes its bill tool from the tools
 * server. Which of the server's tools it uses is still decided here, by name.
 */
@Configuration
@ConditionalOnProperty(name = "nimbus.loop.tools", havingValue = "remote")
public class RemoteTools {

    @Bean
    Tool recentBills(McpWire wire) {
        return new RemoteTool(wire, "recentBills");
    }

}
