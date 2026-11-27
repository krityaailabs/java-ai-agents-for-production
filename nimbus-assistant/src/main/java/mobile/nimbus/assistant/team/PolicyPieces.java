package mobile.nimbus.assistant.team;

import java.util.List;

import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.Reader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The search over the policy documents as a tool: the model asks, and gets the pieces that fit
 * its question. This is what "give the agent our documents as well" comes to. The answer is
 * then written by whichever model called the tool, under whatever instructions that model has.
 */
final class PolicyPieces implements Tool {

    static final String NOTHING = "Nothing in the policy documents is near this question.";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PolicyAnswers answers;

    private final boolean asData;

    /**
     * @param asData false: the extracts go to the model as text. true: as JSON, with the rupee amounts
     *        of the extracts beside them as numbers, which the loop's check on the answer can read
     */
    PolicyPieces(PolicyAnswers answers, boolean asData) {
        this.answers = answers;
        this.asData = asData;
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
        String extracts = hits.isEmpty() ? NOTHING : PolicyAnswers.withSources(question, hits);
        if (!this.asData) {
            return extracts;
        }
        ObjectNode data = JSON.createObjectNode().put("extracts", extracts);
        var amounts = data.putArray("amounts");
        hits.forEach(hit -> Specialists.amounts(hit.text()).forEach(amounts::add));
        return data.toString();
    }

}
