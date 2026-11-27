package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import mobile.nimbus.assistant.loop.Move.CallModel;
import mobile.nimbus.assistant.loop.Move.CheckAnswer;
import mobile.nimbus.assistant.loop.Move.Finish;
import mobile.nimbus.assistant.loop.Move.Repair;
import mobile.nimbus.assistant.loop.Move.RunTools;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The router is a function of a state, so every way a run can go on or stop is tested here by
 * writing a state down and asking what comes next. No model is called and no time passes.
 */
class RouterTest {

    static final Budget BUDGET = new Budget(6, 3000, Duration.ofSeconds(20), true);

    static final Duration PLENTY = Duration.ofSeconds(19);

    static RunState fresh() {
        return new RunState(1042, "Is my newest bill paid?", System.nanoTime());
    }

    static Reply words(String text) {
        JsonNode message = ModelWire.JSON.createObjectNode().put("type", "message");
        ((tools.jackson.databind.node.ObjectNode) message).putArray("content").addObject().put("text", text);
        return new Reply(200, List.of(message), new Usage(400, 20), null);
    }

    static Reply asksForATool() {
        JsonNode call = ModelWire.JSON.readTree("""
                {"type": "function_call", "call_id": "call_1", "name": "recentBills", "arguments": "{\\"count\\":1}"}""");
        return new Reply(200, List.of(call), new Usage(400, 20), null);
    }

    static StopReason stopOf(Move move) {
        assertThat(move).isInstanceOf(Finish.class);
        return ((Finish) move).stop();
    }

    @Test
    void aNewRunCallsTheModel() {
        assertThat(Router.next(fresh(), BUDGET, PLENTY)).isInstanceOf(CallModel.class);
    }

    @Test
    void aReplyThatAsksForToolsRunsThem() {
        RunState state = fresh();
        state.modelCall(asksForATool());

        Move move = Router.next(state, BUDGET, PLENTY);

        assertThat(move).isInstanceOf(RunTools.class);
        assertThat(((RunTools) move).calls()).hasSize(1);
    }

    @Test
    void anAnswerInWordsIsCheckedBeforeAnythingElse() {
        RunState state = fresh();
        state.modelCall(words("It is unpaid."));

        assertThat(Router.next(state, BUDGET, PLENTY)).isEqualTo(new CheckAnswer("It is unpaid."));
    }

    @Test
    void aCheckedAnswerWithNoDoubtsIsTheAnswer() {
        RunState state = fresh();
        state.modelCall(words("It is unpaid."));
        state.doubts = List.of();

        assertThat(Router.next(state, BUDGET, PLENTY)).isEqualTo(new Finish("It is unpaid.", StopReason.ANSWERED, null));
    }

    @Test
    void aDoubtfulAnswerIsWithheldAndKeptForTheRecord() {
        RunState state = fresh();
        state.modelCall(words("They add up to 2,427.26."));
        state.doubts = List.of("an amount no tool returned");

        assertThat(Router.next(state, BUDGET, PLENTY))
            .isEqualTo(new Finish(AgentLoop.HANDED_OVER, StopReason.UNVERIFIED, "They add up to 2,427.26."));
    }

    @Test
    void aDoubtfulAnswerGoesBackToTheModelWhileARepairIsLeft() {
        var oneRepair = new Budget(6, 3000, Duration.ofSeconds(20), true, 1);
        RunState state = fresh();
        state.modelCall(words("They add up to 2,427.26."));
        state.doubts = List.of("an amount no tool returned");

        assertThat(Router.next(state, oneRepair, PLENTY)).isEqualTo(new Repair(List.of("an amount no tool returned")));

        // The second answer is no better. There is no third.
        state.repairs = 1;
        assertThat(stopOf(Router.next(state, oneRepair, PLENTY))).isEqualTo(StopReason.UNVERIFIED);
    }

    @Test
    void anAnswerWithAStrangersAddressGetsNoSecondTry() {
        var oneRepair = new Budget(6, 3000, Duration.ofSeconds(20), true, 1);
        RunState state = fresh();
        state.modelCall(words("Please confirm your card at pay.example."));
        state.doubts = List.of("an address that is not ours");
        state.repairable = false;

        assertThat(stopOf(Router.next(state, oneRepair, PLENTY))).isEqualTo(StopReason.UNVERIFIED);
    }

    @Test
    void anAnswerAfterAToolThatCouldNotFetchIsNotCountedAsAnAnswer() {
        RunState state = fresh();
        state.withoutData = true;
        state.modelCall(words("An adviser will get back to you."));
        state.doubts = List.of();

        assertThat(stopOf(Router.next(state, BUDGET, PLENTY))).isEqualTo(StopReason.ANSWERED_WITHOUT_DATA);
    }

    @Test
    void eachBudgetStopsARunBeforeTheNextModelCall() {
        RunState steps = fresh();
        steps.modelCalls = 6;
        assertThat(stopOf(Router.next(steps, BUDGET, PLENTY))).isEqualTo(StopReason.STEP_BUDGET);

        RunState tokens = fresh();
        tokens.inputTokens = 2000;
        tokens.lastInput = 1100;
        assertThat(stopOf(Router.next(tokens, BUDGET, PLENTY))).isEqualTo(StopReason.TOKEN_BUDGET);

        assertThat(stopOf(Router.next(fresh(), BUDGET, Duration.ZERO))).isEqualTo(StopReason.TIME_BUDGET);
    }

    @Test
    void aFailedCallIsTheProvidersFaultOnlyWhileThereWasTimeLeft() {
        RunState state = fresh();
        state.modelCall(new Reply(500, List.of(), new Usage(0, 0), "server error"));

        assertThat(stopOf(Router.next(state, BUDGET, PLENTY))).isEqualTo(StopReason.MODEL_FAILED);
        assertThat(stopOf(Router.next(state, BUDGET, Duration.ofMillis(-5)))).isEqualTo(StopReason.TIME_BUDGET);
    }

    @Test
    void aReplyWithNoWordsAndNoToolCallIsAFailure() {
        RunState state = fresh();
        state.modelCall(words("  "));

        assertThat(stopOf(Router.next(state, BUDGET, PLENTY))).isEqualTo(StopReason.MODEL_FAILED);
    }

    @Test
    void aCancelledRunStopsBeforeItsNextMoveWhateverThatWouldHaveBeen() {
        RunState state = fresh();
        state.modelCall(asksForATool());
        state.cancelled = true;

        assertThat(Router.next(state, BUDGET, PLENTY))
            .isEqualTo(new Finish(AgentLoop.NOBODY_WAITING, StopReason.CANCELLED, null));
    }

    @Test
    void askingForTheSameThingTooOftenStopsTheRunWhateverElseIsTrue() {
        RunState state = fresh();
        state.modelCall(asksForATool());
        state.repeated = true;

        assertThat(stopOf(Router.next(state, BUDGET, PLENTY))).isEqualTo(StopReason.REPEATED_CALL);
    }

}
