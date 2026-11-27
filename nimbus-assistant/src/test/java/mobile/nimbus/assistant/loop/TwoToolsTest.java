package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The self-service assistant with a second tool, as the profile "twotools" offers it. The real
 * model asked for both tools in one reply; that reply is a recording, and so is its answer.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18141", "nimbus.replay.max-delay-ms=0" })
@ActiveProfiles({ "replay", "twotools" })
class TwoToolsTest {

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

    @Test
    void aQuestionInTwoPartsIsAnsweredFromTwoToolsAskedForInOneReply() {
        Run run = this.loop.run(1042, "What do I owe right now, and which of my last three bills was the highest?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        // One reply of the model, two tool calls, one more reply. Not three model calls.
        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "tool", "tool", "model");
        assertThat(run.steps()).extracting(Step::what).contains("amountDue{}", "recentBills{\"count\": 3}");
        assertThat(run.answer()).contains("₹1,249.62");
    }

}
