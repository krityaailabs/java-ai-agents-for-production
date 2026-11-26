package mobile.nimbus.assistant.loop;

import mobile.nimbus.assistant.access.AccessTokens;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.assist.ToolRefusal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The remote tool against a stand-in that answers from the contract of the tools server. The
 * same files are checked against the real server by its own test, so a change on that side
 * turns up here.
 */
class RemoteToolTest {

    private ContractStandIn server;

    private RemoteTool tool;

    @BeforeEach
    void startStandIn() {
        this.server = ContractStandIn.start();
        this.tool = toolCalled("recentBills");
    }

    @AfterEach
    void stopStandIn() {
        this.server.close();
    }

    private RemoteTool toolCalled(String name) {
        return new RemoteTool(new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")), name, ContractStandIn.pinOf(name));
    }

    @Test
    void theDescriptionIsTheServersAndTheModelIsOfferedNoCustomer() {
        assertThat(this.tool.description()).startsWith("List the most recent bills of the customer");

        JsonNode schema = ModelWire.JSON.readTree(this.tool.parameters());
        assertThat(schema.path("properties").propertyNames()).containsExactly("count");
        assertThat(schema.path("additionalProperties").asBoolean(true)).isFalse();
        assertThat(schema.has("$schema")).isFalse();
    }

    @Test
    void theCustomerTravelsBesideTheArgumentsAndIsTheHosts() {
        String result = this.tool.call(ModelWire.JSON.readTree("{\"count\":1}"), 1042);

        assertThat(result).contains("\"billId\":90311");
        JsonNode sent = this.server.calls.getLast();
        assertThat(ContractStandIn.customerOf(sent).asInt()).isEqualTo(1042);
        assertThat(sent.path("arguments").propertyNames()).containsExactly("count");
        assertThat(sent.path("_meta").path("io.modelcontextprotocol/protocolVersion").asString()).isEqualTo("2026-07-28");
    }

    @Test
    void aToolErrorBecomesARefusalThatTheModelWillRead() {
        assertThatThrownBy(() -> this.tool.call(ModelWire.JSON.readTree("{\"count\":9}"), 1042))
            .isInstanceOf(ToolRefusal.class)
            .hasMessage("count must be between 1 and 3, but was 9");
    }

    @Test
    void whenTheServerCouldNotFetchItIsAFailureAndNotARefusal() {
        // In the contract's examples, billing does not answer for customer 5000.
        assertThatThrownBy(() -> this.tool.call(ModelWire.JSON.readTree("{\"count\":1}"), 5000))
            .isInstanceOf(IllegalStateException.class)
            .isNotInstanceOf(ToolRefusal.class);
    }

    @Test
    void aProtocolErrorIsOurProblemAndNotAMessageForTheModel() {
        RemoteTool notThere = toolCalled("payBill");

        assertThatThrownBy(() -> notThere.call(ModelWire.JSON.readTree("{}"), 1042))
            .isInstanceOf(McpWire.McpFailure.class)
            .isNotInstanceOf(ToolRefusal.class);
    }

    @Test
    void aToolThatTheServerDoesNotListIsNotOffered() {
        assertThat(toolCalled("payBill").available()).isFalse();
    }

    @Test
    void theListIsAskedForOnceWhileTheServerAllowsItToBeKept() {
        this.tool.description();
        this.tool.parameters();
        this.tool.description();

        assertThat(this.server.methods).containsExactly("tools/list");
    }

    @Test
    void withNoTimeToKeepItTheListIsAskedForEveryTime() {
        this.server.ttlMs = 0;

        this.tool.description();
        this.tool.description();

        assertThat(this.server.methods).containsExactly("tools/list", "tools/list");
    }

    @Test
    void aServerThatWasNeverThereMakesTheToolUnavailableAndBreaksNothing() {
        this.server.close();

        assertThat(this.tool.available()).isFalse();
    }

    @Test
    void whenTheListCannotBeRefreshedTheOldOneIsKept() {
        this.server.ttlMs = 0;
        String before = this.tool.description();
        this.server.close();

        assertThat(this.tool.available()).isTrue();
        assertThat(this.tool.description()).isEqualTo(before);
    }

    @Test
    void theLoopLeavesAnUnavailableToolOutOfTheModelCall() {
        this.server.close();
        List<List<Tool>> offered = new ArrayList<>();
        Model model = (instructions, conversation, tools, timeout) -> {
            offered.add(tools);
            return AgentLoopErrorsTest.ANSWER;
        };

        AgentLoop.Run run = new AgentLoop(model, List.of(this.tool), AgentLoopErrorsTest.ROOMY).run(1042, "Is my newest bill paid?");

        assertThat(offered).containsExactly(List.of());
        assertThat(run.answer()).isEqualTo("Done.");
    }

}
