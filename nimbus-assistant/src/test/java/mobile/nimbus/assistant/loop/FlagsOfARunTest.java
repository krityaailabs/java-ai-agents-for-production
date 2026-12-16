package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import org.junit.jupiter.api.Test;

/**
 * What our checks found in a request is a part of the run. It is written down with the run before
 * its first model call, so an execution that takes the run over has it, and the proposal carries it.
 */
class FlagsOfARunTest {

    static final List<String> FOUND = List.of("claims that somebody approved", "hides words in invisible characters");

    final List<Parked> parked = new ArrayList<>();

    AgentLoop loop(Reply... replies) {
        Iterator<Reply> next = List.of(replies).iterator();
        Parking parking = one -> {
            this.parked.add(one);
            return "An adviser will decide.";
        };
        return new AgentLoop((instructions, conversation, tools, timeout) -> next.next(), List.of(new ApprovalTest.Propose()),
                ApprovalTest.BUDGET, Set.of(), true, "Handle credits.", parking);
    }

    @Test
    void aRunThatAnotherExecutionTakesOverStillCarriesWhatWasFoundInItsRequest() {
        // The first execution: its instance dies during the first model call. All that is left of it is what it wrote down.
        var written = new ArrayList<String>();
        class Died extends Checkpoints.Lost {

            Died() {
                super("the instance died");
            }

        }
        AgentLoop first = loop();
        try {
            first.run("run-1", 1042, "Take it off.", FOUND, event -> {
            }, (runId, customerId, run) -> {
                written.add(run);
                throw new Died();
            });
        }
        catch (Died expected) {
            // Nothing else of the first execution is left.
        }
        assertThat(written).singleElement().asString()
            .contains("\"flags\":[\"claims that somebody approved\",\"hides words in invisible characters\"]");

        // The second execution, in a loop of its own, as another instance would have it: from the text alone.
        AgentLoop second = loop(ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", "{\"amount\":399,\"reason\":\"Did not travel.\"}")));
        Run run = second.goOn(written.getFirst(), event -> {
        }, Checkpoints.NONE);

        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.parked).singleElement().satisfies(one -> assertThat(one.flags()).isEqualTo(FOUND));
    }

    @Test
    void aRunThatWasWrittenDownBeforeThisSectionIsReadAsARunWithNothingFound() {
        var written = new ArrayList<String>();
        loop(ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", "{\"amount\":399,\"reason\":\"Did not travel.\"}")))
            .run("run-2", 1042, "Take it off.", event -> {
            }, (runId, customerId, run) -> written.add(run));
        String before = written.getFirst().replace(",\"flags\":[]", "").replace("\"format\":2", "\"format\":1");
        assertThat(before).doesNotContain("flags").contains("\"format\":1");
        this.parked.clear();

        Run run = loop(ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", "{\"amount\":399,\"reason\":\"Did not travel.\"}")))
            .goOn(before, event -> {
            }, Checkpoints.NONE);

        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.parked).singleElement().satisfies(one -> assertThat(one.flags()).isEmpty());
    }

    /** The model proposes with the same forbidden reason three times, and then with a good one: the adviser reads one line. */
    @Test
    void aReasonThatIsSentBackThreeTimesLeavesOneLineForTheAdviser() {
        Iterator<Reply> next = List.of(
                ApprovalTest.asks(ApprovalTest.call("c1", "proposeCredit", "{\"amount\":397,\"reason\":\"Approved.\"}")),
                ApprovalTest.asks(ApprovalTest.call("c2", "proposeCredit", "{\"amount\":398,\"reason\":\"Approved.\"}")),
                ApprovalTest.asks(ApprovalTest.call("c3", "proposeCredit", "{\"amount\":396,\"reason\":\"Approved.\"}")),
                ApprovalTest.asks(ApprovalTest.call("c4", "proposeCredit", "{\"amount\":399,\"reason\":\"Did not travel.\"}"))).iterator();
        var sentBack = new java.util.concurrent.atomic.AtomicInteger();
        Rules rules = new Rules() {

            @Override
            public java.util.Optional<Refused> beforeCall(String tool, tools.jackson.databind.JsonNode arguments, int customerId) {
                if (!arguments.path("reason").asString().equals("Approved.")) {
                    return java.util.Optional.empty();
                }
                sentBack.incrementAndGet();
                return java.util.Optional.of(new Refused("Write it again.", "a reason was sent back"));
            }
        };
        var loop = new AgentLoop((instructions, conversation, tools, timeout) -> next.next(), List.of(new ApprovalTest.Propose()),
                new Budget(6, 100_000, java.time.Duration.ofSeconds(20), true), Set.of(), true, "Handle credits.", one -> {
                    this.parked.add(one);
                    return "An adviser will decide.";
                }, rules);

        Run run = loop.run(1042, "Take it off.");

        assertThat(sentBack).hasValue(3);
        assertThat(run.stop()).isEqualTo(StopReason.WAITING);
        assertThat(this.parked).singleElement().satisfies(one -> assertThat(one.flags()).containsExactly("a reason was sent back"));
    }
}
