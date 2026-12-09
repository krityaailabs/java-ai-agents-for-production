package mobile.nimbus.integration.letters;

import java.util.List;
import java.util.Set;

/** What the agent's service says about one letter. The route reads the team; the rest travels with the letter. */
public record TriageResult(String letterId, String team, Integer customerId, Integer billId, String question, List<String> dropped) {

    static final Set<String> TEAMS = Set.of("billing", "network", "porting", "general");

    /** The answer, if its team is one of ours: the team becomes a folder name, so nothing else may pass. */
    public TriageResult known() {
        if (this.team == null || !TEAMS.contains(this.team)) {
            throw new IllegalStateException("The agent named a team the route does not know: " + this.team);
        }
        return this;
    }

    /** A billing letter that the agent can draft an answer for: it names its customer and asks something. */
    public boolean draftable() {
        return "billing".equals(this.team) && this.customerId != null && this.question != null && !this.question.isBlank();
    }
}
