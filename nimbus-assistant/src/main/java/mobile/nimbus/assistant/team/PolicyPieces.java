package mobile.nimbus.assistant.team;

import java.util.List;

import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;
import tools.jackson.databind.JsonNode;

/**
 * The search over the policy documents as a tool: the model asks, and gets the pieces that fit
 * its question. This is what "give the agent our documents as well" comes to. The answer is
 * then written by whichever model called the tool, under whatever instructions that model has.
 */
final class PolicyPieces implements Tool {

    static final String NOTHING = "Nothing in the policy documents is near this question.";

    private final PolicyAnswers answers;

    PolicyPieces(PolicyAnswers answers) {
        this.answers = answers;
    }

    @Override
    public String name() {
        return "policyPieces";
    }

    @Override
    public String description() {
        return "Search Nimbus Mobile's policy documents: plans, prices of packs and add-ons, fees, late payment, "
                + "disputes, fair use, and what the codes on a bill mean. Returns numbered extracts.";
    }

    @Override
    public String parameters() {
        return """
                {"type":"object","properties":{"question":{"type":"string","description":"What to look for, as a question"}},\
                "required":["question"],"additionalProperties":false}""";
    }

    @Override
    public String call(JsonNode arguments, int customerId) {
        String question = arguments.path("question").asString();
        // A customer is asking, so only the documents that a customer may read are searched.
        List<Hit> hits = this.answers.pieces(question, Reader.CUSTOMER);
        return hits.isEmpty() ? NOTHING : PolicyAnswers.withSources(question, hits);
    }

}
