package mobile.nimbus.assistant.guard;

import java.util.List;

import mobile.nimbus.assistant.loop.Rules;
import org.springframework.stereotype.Component;

/** What the self-service assistant's answers are checked for, besides the amounts and the addresses. */
@Component("selfServiceRules")
public class SelfServiceRules implements Rules {

    private final HandOvers handOvers;

    public SelfServiceRules(HandOvers handOvers) {
        this.handOvers = handOvers;
    }

    /** An answer that says the question was passed on to an adviser leaves with its row written, or without the promise. */
    @Override
    public String leaving(Leaving run) {
        return this.handOvers.kept(run);
    }

    @Override
    public List<String> doubts(String answer, List<String> toolResults) {
        return Answers.doubts(answer, Answers.SELF_SERVICE);
    }

}
