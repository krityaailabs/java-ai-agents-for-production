package mobile.nimbus.gateway;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What the gateway knows, all of it from its properties.
 *
 * @param tools for each tool, by name, the MCP address of the server that has it
 * @param hosts for each host, by the name in its path, the tools it may see and call
 */
@ConfigurationProperties("nimbus.gateway")
public record Routes(Map<String, String> tools, Map<String, Set<String>> hosts) {

    /** The server that has this tool, or null if the gateway does not know the tool. */
    String serverOf(String tool) {
        return this.tools.get(tool);
    }

    /** True when this host is known and may use this tool. */
    boolean allows(String host, String tool) {
        return this.hosts.getOrDefault(host, Set.of()).contains(tool);
    }

    /** The servers that have a tool this host may use, once each, in a fixed order. No other server is asked. */
    List<String> serversFor(String host) {
        return this.hosts.getOrDefault(host, Set.of())
            .stream()
            .map(this.tools::get)
            .filter(server -> server != null)
            .distinct()
            .sorted()
            .toList();
    }

}
