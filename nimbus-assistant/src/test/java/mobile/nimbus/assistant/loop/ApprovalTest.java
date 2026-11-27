package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import mobile.nimbus.assistant.assist.ToolRefusal;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.Step;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * A tool call that is a proposal: the run stops, a person is asked, and the model is not told
 * what the tool returned. The model and the tools are played by the test.
 */
class ApprovalTest {

    static final Budget BUDGET = new Budget(6, 6000, Duration.ofSeconds(20), true, 1);

    /** A tool that only reads, and remembers how often it ran. */
    static class Bills implements Tool {

        int ran;

        public String name() {
            return "recentBills";
        }

        public String description() {
            return "The customer's bills.";
        }

        public String parameters() {
            return "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}";
        }

        public String call(JsonNode arguments, int customerId) {
            this.ran++;
            return "[{\"billId\":90311,\"lines\":[{\"code\":\"ROAM\",\"amount\":399.0}]}]";
        }

    }

    /** A tool whose call is a proposal. It checks the amount, as the tools server does, and changes nothing. */
    static class Propose extends Bills {

        @Override
        public String name() {
            return "proposeCredit";
        }

        @Override
        public boolean needsApproval() {
            return true;
        }

        @Override
        public String call(JsonNode arguments, int customerId) {
            this.ran++;
            if (arguments.path("amount").asDouble() > 399) {
                throw new ToolRefusal("The amount must be at most 399.00");
            }
            return "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":" + arguments.path("amount") + "}";
        }

    }

    final Bills bills = new Bills();

    final Propose propose = new Propose();

    final List<Parked> parked = new ArrayList<>();

    /** What the model was sent, call by call. */
    final List<List<JsonNode>> sent = new ArrayList<>();

    static JsonNode call(String id, String tool, String arguments) {
        return ModelWire.JSON.createObjectNode().put("type", "function_call").put("call_id", id).put("name", tool)
            .put("arguments", arguments);
    }

    static Reply asks(JsonNode... calls) {
        return new Reply(200, List.of(calls), new Usage(600, 30), null);
    }

    AgentLoop loop(Reply... replies) {
        Iterator<Reply> next = List.of(replies).iterator();
        Model model = (instructions, conversation, tools, timeout) -> {
            this.sent.add(List.copyOf(conversation));
            return next.next();
        };
        Parking parking = one -> {
            this.parked.add(one);
            return "An adviser will decide. Your reference is " + one.runId() + ".";
        };
        return new AgentLoop(model, List.of(this.bills, this.propose), BUDGET, Set.of(), true, "Handle credits.", parking);
    }

    @Test
    void aProposalStopsTheRunAndTheCustomerGetsTheSentenceOfWhoeverKeepsIt() {
        AgentLoop loop = loop(asks(call("c1", "recentBills", "{}")), asks(call("c2", "proposeCredit", "{\"amount\":399}")));

        Run run = loop.run("run-1", 1042, "Take the roaming pack off my bill.", event -> {
        });

        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(run.answer()).isEqualTo("An adviser will decide. Your reference is run-1.");
        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "tool", "model", "pause");
        // Two model calls, and no third: nothing is sent to the model while a person decides.
        assertThat(this.sent).hasSize(2);
        assertThat(this.parked).hasSize(1);
        Parked one = this.parked.getFirst();
        assertThat(one.runId()).isEqualTo("run-1");
        assertThat(one.customerId()).isEqualTo(1042);
        assertThat(one.question()).isEqualTo("Take the roaming pack off my bill.");
        assertThat(one.proposal()).isEqualTo(new Proposal("c2", "proposeCredit", "{\"amount\":399}",
                "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}"));
    }

    @Test
    void aProposalThatTheToolRefusesGoesBackToTheModelAndNoPersonIsAsked() {
        AgentLoop loop = loop(asks(call("c1", "proposeCredit", "{\"amount\":500}")),
                RouterTest.words("I will pass this on to an adviser."));

        Run run = loop.run("run-2", 1042, "Give me 500 back.", event -> {
        });

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(this.parked).isEmpty();
        // The refusal is the result of the call, as for any tool.
        assertThat(this.sent.get(1).getLast().path("output").asString()).isEqualTo("The amount must be at most 399.00");
    }

    @Test
    void aSecondProposalInTheSameReplyIsNotKeptAndTheModelWillBeToldSo() {
        AgentLoop loop = loop(asks(call("c1", "proposeCredit", "{\"amount\":399}"), call("c2", "proposeCredit", "{\"amount\":100}"),
                call("c3", "recentBills", "{}")));

        Run run = loop.run("run-3", 1042, "Take both off.", event -> {
        });

        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.parked).hasSize(1);
        assertThat(this.parked.getFirst().proposal().callId()).isEqualTo("c1");
        // The other calls of the reply have their results. The first proposal has none yet: the decision will be its result.
        assertThat(this.bills.ran).isEqualTo(1);
        assertThat(run.steps()).extracting(Step::kind).containsExactly("model", "pause", "tool", "tool");
        assertThat(run.steps().get(2).outcome()).startsWith("One proposal can go to a person");
        assertThat(run.steps().get(3).what()).startsWith("recentBills");
    }

    @Test
    void theSameProposalTwiceInOneReplyIsOneProposalAndTheModelIsNotToldThatItHasAResult() {
        AgentLoop loop = loop(asks(call("c1", "proposeCredit", "{\"amount\":399}"), call("c2", "proposeCredit", "{\"amount\":399}")));

        Run run = loop.run("run-4", 1042, "Take it off. Take it off.", event -> {
        });

        assertThat(this.parked).hasSize(1);
        assertThat(this.propose.ran).isEqualTo(1);
        assertThat(run.steps().getLast().outcome()).startsWith("One proposal can go to a person");
    }

    @Test
    void aLoopWithAToolThatNeedsApprovalAndNowhereToWaitIsNotBuilt() {
        assertThatThrownBy(() -> new AgentLoop((instructions, conversation, tools, timeout) -> null,
                List.of(this.bills, this.propose), BUDGET, Set.of(), true, "Handle credits.", null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("needs a place where its runs wait");
    }

    @Test
    void aRunThatWaitsIsNeitherSentToTheModelNorEnded() {
        RunState state = RouterTest.fresh();
        state.waiting = new Proposal("c2", "proposeCredit", "{}", "{}");

        assertThat(Router.next(state, BUDGET, Duration.ofSeconds(19))).isEqualTo(new Move.Pause(state.waiting));
    }

}
