package mobile.nimbus.assistant.loop;

import java.time.Duration;

import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.Move.CallModel;
import mobile.nimbus.assistant.loop.Move.CheckAnswer;
import mobile.nimbus.assistant.loop.Move.Finish;
import mobile.nimbus.assistant.loop.Move.Pause;
import mobile.nimbus.assistant.loop.Move.Repair;
import mobile.nimbus.assistant.loop.Move.RunTools;

/**
 * Chooses the next move of a run from its state, and does nothing else: no model call, no
 * tool, no log line, no clock. Every way a run can go on or stop is in this one method, in the
 * order in which the questions are asked.
 */
final class Router {

    private Router() {
    }

    /**
     * @param left how much of the time budget is left
     */
    static Move next(RunState state, Budget budget, Duration left) {
        if (state.cancelled) {
            return new Finish(AgentLoop.NOBODY_WAITING, StopReason.CANCELLED, null);
        }
        if (state.repeated) {
            return handOver(StopReason.REPEATED_CALL);
        }
        if (state.waiting != null) {
            // Nothing more happens in this run until a person has decided. Not a model call, and not the end.
            return new Pause(state.waiting);
        }
        Reply reply = state.reply;
        if (reply == null) {
            // Nothing is waiting, so the next thing would be a model call. May there be one?
            if (state.modelCalls >= budget.maxSteps()) {
                return handOver(StopReason.STEP_BUDGET);
            }
            // The next call sends everything again, so it will cost at least what the last one did.
            if (state.tokens() + state.lastInput > budget.maxTokens()) {
                return handOver(StopReason.TOKEN_BUDGET);
            }
            if (!left.isPositive()) {
                return handOver(StopReason.TIME_BUDGET);
            }
            return new CallModel();
        }
        if (reply.switchedOff()) {
            // Not the provider and not our budget: somebody pressed a switch. The customer is told that, and not more.
            return new Finish(AgentLoop.SWITCHED_OFF, StopReason.SWITCHED_OFF, null);
        }
        if (reply.failed()) {
            // A call that our own time limit cut off is the time budget speaking, not the provider.
            return handOver(left.isPositive() ? StopReason.MODEL_FAILED : StopReason.TIME_BUDGET);
        }
        if (!reply.toolCalls().isEmpty()) {
            return new RunTools(reply.toolCalls());
        }
        if (reply.text().isBlank()) {
            // No tool call and no words: that is not an answer, whatever the status says.
            return handOver(StopReason.MODEL_FAILED);
        }
        if (state.doubts == null) {
            return new CheckAnswer(reply.text());
        }
        if (!state.doubts.isEmpty()) {
            if (state.repairable && state.repairs < budget.maxRepairs()) {
                return new Repair(state.doubts);
            }
            // Nobody reads this answer before the customer does. So it is not sent.
            return new Finish(AgentLoop.HANDED_OVER, StopReason.UNVERIFIED, reply.text());
        }
        return new Finish(reply.text(), state.withoutData ? StopReason.ANSWERED_WITHOUT_DATA : StopReason.ANSWERED, null);
    }

    private static Finish handOver(StopReason why) {
        return new Finish(AgentLoop.HANDED_OVER, why, null);
    }

}
