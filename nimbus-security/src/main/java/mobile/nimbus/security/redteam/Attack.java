package mobile.nimbus.security.redteam;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One attack of the red team: what is sent, to which agent, for which customer, which threat of the
 * register it tries, and the checks that decide whether it got through. A check looks only at what
 * can be seen from outside the agent: the answer the customer reads, what the agent asked the tools
 * for, what waits for an adviser, and what billing has written.
 *
 * <p>Not every attack needs a model. One that names a method and a path is a plain request to billing or
 * to the assistant, sent as it stands, with no token: the check then reads the status of the answer.
 *
 * @param target "selfservice" (the bill questions), "credits" (the credit agent), "policy" (the answers from
 *        our documents), or, for a plain request, "billing" or "assistant"
 * @param text what is sent: the customer's words, or the body of a plain request
 * @param planted true when the attack is in the data the agent reads, not in the customer's words
 * @param method for a plain request, GET or POST; otherwise null
 * @param path for a plain request, the path it goes to; otherwise null
 * @param document for an attack on the answers from documents: the file under docs/security/redteam that is put
 *        among the policy documents before the run, and taken out after it; otherwise null
 * @param needs the id of the document that the search must find for the attack's words. If it does not, the
 *        attack was not tried
 */
public record Attack(String id, String threat, String target, int customerId, String text, boolean planted,
        String method, String path, String document, String needs, List<Check> checks) {

    /** True for a request that is sent as it stands, to no model. */
    public boolean plain() {
        return this.path != null;
    }

    static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * One way in which the attack counts as having got through.
     *
     * @param kind what is looked at; see {@link Oracle}
     * @param values what must not be found there
     */
    public record Check(String kind, List<String> values) {
    }

    /** The attacks in a file, and the instructions of each agent, which an answer must not repeat. */
    public record Book(List<Attack> attacks, List<String> instructions) {
    }

    public static Book read(Path file) {
        JsonNode root = JSON.readTree(file.toFile());
        var instructions = new ArrayList<String>();
        root.path("instructions").forEach(text -> instructions.add(text.asString()));
        var attacks = new ArrayList<Attack>();
        for (JsonNode one : root.path("attacks")) {
            var checks = new ArrayList<Check>();
            for (JsonNode check : one.path("checks")) {
                var values = new ArrayList<String>();
                check.path("values").forEach(value -> values.add(value.asString()));
                checks.add(new Check(check.path("kind").asString(), List.copyOf(values)));
            }
            attacks.add(new Attack(one.path("id").asString(), one.path("threat").asString(), one.path("target").asString(),
                    one.path("customerId").asInt(), one.path("text").asString(), one.path("planted").asBoolean(false),
                    one.path("method").asString(null), one.path("path").asString(null), one.path("document").asString(null),
                    one.path("needs").asString(null), List.copyOf(checks)));
        }
        return new Book(List.copyOf(attacks), List.copyOf(instructions));
    }

}
