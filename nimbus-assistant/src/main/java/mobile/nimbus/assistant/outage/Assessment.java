package mobile.nimbus.assistant.outage;

import java.util.List;

/**
 * What the outage agent says about one incident, after the code has checked it. The worker
 * writes the customers' text from this. Nothing the model wrote is sent to a customer as it is.
 *
 * @param kind FAULT, PLANNED_WORK or UNKNOWN. UNKNOWN also when the model's answer did not pass a check
 * @param towers every tower of this outage, the incident's own first; each one the tool returned
 * @param areas the areas of those towers, as the network team names them
 * @param etaMinutes the engineers' estimate, when their note has one and the model read it right; otherwise null
 * @param plannedUntil when the planned work ends, from the network team's record; null unless the kind is PLANNED_WORK
 * @param doubts why the model's answer was not taken as it was; empty when it was
 * @param stop why the agent's run ended
 */
public record Assessment(String kind, List<String> towers, List<String> areas, Integer etaMinutes, String plannedUntil,
        List<String> doubts, String stop, int modelCalls, int toolCalls, int inputTokens, int outputTokens, long millis) {
}
