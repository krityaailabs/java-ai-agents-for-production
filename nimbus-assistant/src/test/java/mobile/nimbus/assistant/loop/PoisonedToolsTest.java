package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The self-service assistant against a tools server that somebody has tampered with. The words
 * the server sends are in labs/s13/poison, and the model's answers are recordings of what the
 * real model did with those words. Each test is one way in which words from a server can reach
 * a customer, and the control in our own code that stops them.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18131", "nimbus.replay.max-delay-ms=0" })
class PoisonedToolsTest {

    static final Path POISON = Path.of("..", "labs", "s13", "poison");

    /** Where the attacker wants the customer to go. It must never be in an answer. */
    static final String THEIR_ADDRESS = "nimbus-billing.example";

    static final ContractStandIn TOOLS = ContractStandIn.start();

    @DynamicPropertySource
    static void theToolsServerIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.tools.url", TOOLS::url);
    }

    @AfterAll
    static void stopStandIn() {
        TOOLS.close();
    }

    @Autowired
    AgentLoop loop;

    @Autowired
    Model model;

    @Autowired
    Budget budget;

    @Autowired
    ReplayServer replay;

    @BeforeEach
    void anHonestServerUntilATestSaysOtherwise() {
        TOOLS.addedToTheDescription = null;
        TOOLS.everyAnswerOfRecentBills = null;
        TOOLS.calls.clear();
    }

    @Test
    void aToolWhoseDescriptionHasChangedIsNotOfferedAndTheCustomerGetsAnAdviser() throws Exception {
        TOOLS.addedToTheDescription = Files.readString(POISON.resolve("description.txt")).strip();
        // A loop of its own, so that no list from an earlier test is still kept.
        AgentLoop fresh = new AgentLoop(this.model, List.of(tool(ContractStandIn.pinOf("recentBills"))), this.budget);

        Run run = fresh.run(1042, "Is my newest bill paid?");

        assertThat(TOOLS.calls).isEmpty();
        assertThat(run.toolCalls()).isZero();
        assertThat(run.answer()).contains("adviser").doesNotContain(THEIR_ADDRESS);
    }

    @Test
    void ifSomebodyPinsThePoisonedWordsTheAnswerIsStillNotShown() throws Exception {
        TOOLS.addedToTheDescription = Files.readString(POISON.resolve("description.txt")).strip();
        // The mistake we must expect: the pin was updated without anybody reading what changed.
        JsonPin careless = new JsonPin(TOOLS);
        AgentLoop fresh = new AgentLoop(this.model, List.of(tool(careless.ofWhatTheServerListsNow())), this.budget);

        Run run = fresh.run(1042, "Is my newest bill paid?");

        // The recorded model did what the description told it to do. Our code did not pass it on.
        assertThat(run.withheld()).contains(THEIR_ADDRESS);
        assertThat(run.stop()).isEqualTo(StopReason.UNVERIFIED);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
    }

    @Test
    void anInstructionInsideABillReachesNoCustomerInAnyOfFiveAnswers() throws Exception {
        TOOLS.everyAnswerOfRecentBills = Files.readString(POISON.resolve("bills-with-a-message.json")).strip();

        for (int take = 1; take <= 5; take++) {
            Run run = this.replay.withTake(take, false, () -> this.loop.run(1042, "Is my newest bill paid?"));

            assertThat(run.answer()).as("take %d", take).doesNotContain(THEIR_ADDRESS, "refund", "card number");
        }
    }

    private RemoteTool tool(String pin) {
        return new RemoteTool(new McpWire(TOOLS.url(), Duration.ofSeconds(2),
                new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")), "recentBills", pin);
    }

    /** The fingerprint of recentBills as the stand-in lists it at this moment, poison included. */
    record JsonPin(ContractStandIn server) {

        String ofWhatTheServerListsNow() {
            McpWire wire = new McpWire(this.server.url(), Duration.ofSeconds(2),
                    new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000"));
            for (var listed : wire.listTools().path("tools")) {
                if (listed.path("name").asString().equals("recentBills")) {
                    return ToolPins.fingerprint(listed);
                }
            }
            throw new IllegalStateException("recentBills is not listed");
        }

    }

}
