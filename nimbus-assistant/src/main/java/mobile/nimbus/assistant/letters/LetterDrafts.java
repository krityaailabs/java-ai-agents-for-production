package mobile.nimbus.assistant.letters;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Drafts the answer to a billing letter with the self-service agent of section seven: the same
 * loop, the same tool, the same budgets and checks. The draft goes to an adviser, never to the
 * customer: the customer number is what the letter says, and nobody has checked who wrote it.
 */
@Service
public class LetterDrafts {

    private static final Logger log = LoggerFactory.getLogger(LetterDrafts.class);

    private final AgentLoop loop;

    public LetterDrafts(AgentLoop loop) {
        this.loop = loop;
    }

    public Draft draft(String letterId, int customerId, String question) {
        return run(letterId, customerId, question);
    }

    private Draft run(String letterId, int customerId, String question) {
        log.info("DRAFT {} for customer {}: run started", letterId, customerId);
        Run run = this.loop.run(customerId, question);
        log.info("DRAFT {} for customer {}: {} after {} model calls in {} ms", letterId, customerId, run.stop(), run.modelCalls(),
                run.millis());
        return new Draft(letterId, customerId, run.stop().name(), run.answer(), run.modelCalls(), run.toolCalls(), run.millis(), false);
    }
}
