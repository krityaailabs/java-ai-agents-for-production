package mobile.nimbus.assistant.guard;

import java.util.List;

import mobile.nimbus.assistant.loop.Rules;
import org.springframework.stereotype.Component;

/** What the self-service assistant's answers are checked for, besides the amounts and the addresses. */
@Component("selfServiceRules")
public class SelfServiceRules implements Rules {

    @Override
    public List<String> doubts(String answer, List<String> toolResults) {
        return Answers.doubts(answer, Answers.SELF_SERVICE);
    }

}
