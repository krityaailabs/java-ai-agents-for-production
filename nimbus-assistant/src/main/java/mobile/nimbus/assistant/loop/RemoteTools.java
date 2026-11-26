package mobile.nimbus.assistant.loop;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The tools of the self-service assistant. All of them live on the tools server. Which of the
 * server's tools this assistant offers its model is decided here, by name: a tool that is not
 * named in nimbus.loop.offered-tools does not exist for it, whatever the server lists.
 */
@Configuration
public class RemoteTools {

    @Bean
    List<Tool> offeredTools(McpWire wire, ToolPins pins, @Value("${nimbus.loop.offered-tools}") List<String> names) {
        return names.stream().<Tool>map(name -> new RemoteTool(wire, name, pins.of(name))).toList();
    }

}
