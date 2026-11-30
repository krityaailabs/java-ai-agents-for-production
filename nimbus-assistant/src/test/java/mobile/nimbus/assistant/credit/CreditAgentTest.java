package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.loop.McpWire;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import mobile.nimbus.assistant.loop.Tool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The credit agent with a model that a test plays, so that what the agent is made of can be
 * checked without a recording: its instructions, and the tools it shows its model.
 */
class CreditAgentTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    final ContractStandIn server = ContractStandIn.start();

    @AfterEach
    void stopServer() {
        this.server.close();
    }

    static Reply words(String text) {
        JsonNode message = JSON.readTree("{\"type\":\"message\",\"content\":[{\"text\":" + JSON.writeValueAsString(text) + "}]}");
        return new Reply(200, List.of(message), new Usage(500, 20), null);
    }

    CreditAgent agent(Model model, String... tools) {
        var wire = new McpWire(this.server.url(), Duration.ofSeconds(2),
                new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000"));
        var pins = new java.util.HashMap<String, String>();
        for (String tool : tools) {
            pins.put(tool, ContractStandIn.pinOf(tool));
        }
        return new CreditAgent(model, wire, new CreditSettings(List.of(tools), List.of("proposeCredit"), pins, 6, 6000, Duration.ofSeconds(20)),
                TestDatabase.credits(), TestDatabase.handOvers(), TestDatabase.switches());
    }

    @Test
    void theAgentHasInstructionsOfItsOwnAndShowsItsModelOnlyTheToolsItWasGiven() {
        var instructions = new ArrayList<String>();
        var offered = new ArrayList<String>();
        Model model = (system, conversation, tools, timeout) -> {
            instructions.add(system);
            tools.stream().map(Tool::name).forEach(offered::add);
            return words("I will pass this on to an adviser.");
        };

        Run run = agent(model, "recentBills").handle(1042, TestDatabase.typed("Take the roaming pack off my bill."), event -> {
        }).run();

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(instructions).containsExactly(CreditAgent.INSTRUCTIONS);
        // The server lists a tool that writes credits. This agent was not given it, so its model never hears of it.
        assertThat(offered).containsExactly("recentBills");
    }

    @Test
    void aToolThatNobodyPinnedIsNotOfferedEvenWhenItIsNamed() {
        var offered = new ArrayList<String>();
        Model model = (system, conversation, tools, timeout) -> {
            tools.stream().map(Tool::name).forEach(offered::add);
            return words("I will pass this on to an adviser.");
        };
        var wire = new McpWire(this.server.url(), Duration.ofSeconds(2),
                new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000"));
        var settings = new CreditSettings(List.of("recentBills", "applyCredit"), List.of(),
                Map.of("recentBills", ContractStandIn.pinOf("recentBills")), 6, 6000, Duration.ofSeconds(20));

        new CreditAgent(model, wire, settings, TestDatabase.credits(), TestDatabase.handOvers(), TestDatabase.switches()).handle(1042, TestDatabase.typed("Take the roaming pack off my bill."), event -> {
        });

        assertThat(offered).containsExactly("recentBills");
    }

}
