package mobile.nimbus.security.egress;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The first control of egress is in the tools: a model cannot send data anywhere a tool does not
 * take it. No tool of the tools server takes an address, a host or a link from the model. A tool
 * that needs one gets a list of the places it may go, in code, and this test is changed with it.
 */
class NoToolTakesAnAddressTest {

    static final Path TOOLS = Path.of("..", "contracts", "nimbus-tools", "tools-list.json");

    /** Words in a parameter's name, description or format that say it is a place. */
    static final Pattern PLACE = Pattern.compile("(?i)\\b(url|uri|link|host|hostname|endpoint|webhook|callback|e-?mail|address|domain|ip)\\b|\"format\"\\s*:\\s*\"(uri|url|email|hostname|ipv4|ipv6)\"");

    @Test
    void noParameterOfAnyToolIsAPlace() {
        JsonNode tools = JsonMapper.builder().build().readTree(TOOLS.toFile());
        var places = new ArrayList<String>();
        for (JsonNode tool : tools) {
            tool.path("inputSchema").path("properties").properties().forEach(parameter -> {
                String said = parameter.getKey() + " " + parameter.getValue().toString();
                if (PLACE.matcher(said.replaceAll("([a-z])([A-Z])", "$1 $2")).find()) {
                    places.add(tool.path("name").asString() + "(" + parameter.getKey() + "): " + parameter.getValue());
                }
            });
        }
        assertThat(tools.size()).isPositive();
        assertThat(places).isEmpty();
    }

    @Test
    void theTestWouldSeeAToolThatTakesALink() {
        String webhook = "notifyUrl {\"type\":\"string\",\"description\":\"Where to send the result\"}";
        String email = "to {\"type\":\"string\",\"format\":\"email\"}";

        assertThat(List.of(webhook, email))
            .allSatisfy(said -> assertThat(PLACE.matcher(said.replaceAll("([a-z])([A-Z])", "$1 $2")).find()).isTrue());
    }

}
