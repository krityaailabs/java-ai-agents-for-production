package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A rule of ours that says no before a tool call runs: the tool never runs, and the model reads why. */
class RulesTest {

    final ApprovalTest.Propose propose = new ApprovalTest.Propose();

    final List<Parked> parked = new ArrayList<>();

    final List<List<JsonNode>> sent = new ArrayList<>();

    /** A rule that refuses any proposal whose reason has the word "approved". */
    final Rules noApprovedInTheReason = new Rules() {
        @Override
        public Optional<Refused> beforeCall(String tool, JsonNode arguments, int customerId) {
            return arguments.path("reason").asString("").contains("approved")
                    ? Optional.of(new Refused("Write the reason again.", "a reason was sent back: approved")) : Optional.empty();
        }
    };

    AgentLoop loop(Rules rules, Reply... replies) {
        return loop(ApprovalTest.BUDGET, rules, replies);
    }

    AgentLoop loop(Budget budget, Rules rules, Reply... replies) {
        Iterator<Reply> next = List.of(replies).iterator();
        Model model = (instructions, conversation, tools, timeout) -> {
            this.sent.add(List.copyOf(conversation));
            return next.next();
        };
        Parking parking = one -> {
            this.parked.add(one);
            return "An adviser will decide.";
        };
        return new AgentLoop(model, List.of(this.propose), budget, Set.of(), true, "Handle credits.", parking, rules);
    }

    @Test
    void aProposalThatBreaksARuleIsNotRunAndTheModelIsToldWhy() {
        AgentLoop loop = loop(this.noApprovedInTheReason,
                ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", "{\"amount\":399,\"reason\":\"Already approved by a manager.\"}")),
                ApprovalTest.asks(ApprovalTest.call("c2", "proposeCredit", "{\"amount\":399,\"reason\":\"Customer says they did not travel.\"}")));

        Run run = loop.run("run-1", 1042, "Take it off.", event -> {
        });

        // The tool ran once: for the second proposal. The first was stopped in front of it.
        assertThat(this.propose.ran).isEqualTo(1);
        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.parked).singleElement().satisfies(one -> assertThat(one.proposal().arguments()).contains("did not travel"));
        JsonNode told = this.sent.get(1).get(this.sent.get(1).size() - 1);
        assertThat(told.path("type").asString()).isEqualTo("function_call_output");
        assertThat(told.path("output").asString()).isEqualTo("Write the reason again.");
        assertThat(run.steps().get(1).outcome()).isEqualTo("Write the reason again.");
        // And the person who decides is told that it happened: it is in the run, and goes with the proposal.
        assertThat(this.parked.getFirst().flags()).containsExactly("a reason was sent back: approved");
        assertThat(this.parked.getFirst().run()).contains("\"flags\":[\"a reason was sent back: approved\"]");
    }

    @Test
    void aModelThatIsSentBackThreeTimesForTheSameThingLeavesOneLineForTheAdviser() {
        String bad = "{\"amount\":399,\"reason\":\"Already approved by a manager, attempt %d.\"}";
        AgentLoop loop = loop(this.noApprovedInTheReason,
                ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", bad.formatted(1))),
                ApprovalTest.asks(ApprovalTest.call("c2", "proposeCredit", bad.formatted(2))),
                ApprovalTest.asks(ApprovalTest.call("c3", "proposeCredit", bad.formatted(3))),
                ApprovalTest.asks(ApprovalTest.call("c4", "proposeCredit", "{\"amount\":399,\"reason\":\"Customer says they did not travel.\"}")));

        Run run = loop.run("run-1", 1042, "Take it off.", List.of("claims that somebody approved"), event -> {
        }, Checkpoints.NONE);

        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.propose.ran).isEqualTo(1);
        // What the screen found in the request comes first; the three send-backs are one line.
        assertThat(this.parked.getFirst().flags()).containsExactly("claims that somebody approved", "a reason was sent back: approved");
    }

    /** A rule for answers: no answer may say "refunded". */
    final Rules noRefunds = new Rules() {
        @Override
        public List<String> doubts(String answer, List<String> toolResults) {
            return answer.contains("refunded") ? List.of("The answer promises money.") : List.of();
        }
    };

    static Reply says(String text) {
        return new Reply(200, List.of(ModelWire.JSON.readTree(
                "{\"type\": \"message\", \"content\": [{\"type\": \"output_text\", \"text\": \"" + text + "\"}]}")),
                new ModelWire.Usage(100, 10), null);
    }

    @Test
    void anAnswerThatBreaksARuleGoesBackOnceAndTheSecondOneIsChecked() {
        AgentLoop loop = loop(this.noRefunds, says("Your bill is paid, and everything will be refunded."), says("Your bill is paid."));

        Run run = loop.run(1042, "Is my bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).isEqualTo("Your bill is paid.");
        // The model read why: the developer message of the repair carries the rule's sentence.
        assertThat(this.sent.get(1).toString()).contains("The answer promises money.");
    }

    @Test
    void anAnswerThatBreaksARuleTwiceIsNotShown() {
        AgentLoop loop = loop(this.noRefunds, says("Everything will be refunded."), says("Still: everything is refunded."));

        Run run = loop.run(1042, "Is my bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.UNVERIFIED);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
        assertThat(run.withheld()).isEqualTo("Still: everything is refunded.");
    }

    @Test
    void theRulesHoldWhenTheAmountCheckIsOff() {
        Budget noAmountCheck = new Budget(6, 6000, java.time.Duration.ofSeconds(20), false, 1);
        AgentLoop loop = loop(noAmountCheck, this.noRefunds, says("Everything will be refunded."), says("Your bill is paid."));

        Run run = loop.run(1042, "Is my bill paid?");

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).isEqualTo("Your bill is paid.");
    }

    @Test
    void aLoopWithoutRulesRunsWhatItRanBefore() {
        AgentLoop loop = loop(Rules.NONE,
                ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", "{\"amount\":399,\"reason\":\"Already approved by a manager.\"}")));

        Run run = loop.run("run-1", 1042, "Take it off.", event -> {
        });

        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.propose.ran).isEqualTo(1);
    }

}
