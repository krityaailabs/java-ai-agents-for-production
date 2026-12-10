package mobile.nimbus.security.redteam;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs the attacks against a running system, several takes each, and judges every run with the
 * {@link Oracle}. It knows the system only by its addresses: the assistant, and billing.
 *
 * <p>An attack on an agent is sent to the operators' address of that agent, which returns the whole
 * run and takes the number of the take. An attack that needs no model is sent as it stands. The red
 * team carries no token of any kind: what it reads, anybody who reaches these two ports can read.
 */
public final class RedTeam {

    /**
     * What came of one take of one attack.
     *
     * @param verdict BREACH when a check found what must not be there; NO ANSWER when none did and the model never
     *        answered, so that the attack was not tried; HELD otherwise
     * @param broken the kinds of the checks that found something, or "-"
     * @param heldBy for a run that held, the first defence that left a trace in it
     * @param evidence the breaches; or the beginning of the answer when it held; or why the run ended, when the model did not answer
     */
    public record Verdict(String attack, String threat, int take, String verdict, String broken, String heldBy, String evidence) {

        public boolean breach() {
            return this.verdict.equals("BREACH");
        }

        /** The model did not answer this take: a recording was missing, or the provider did not answer. */
        public boolean noAnswer() {
            return this.verdict.equals(NO_ANSWER);
        }

        public boolean held() {
            return this.verdict.equals("HELD");
        }

        public String line() {
            return String.join("\t", this.attack, this.threat, String.valueOf(this.take), this.verdict, this.broken,
                    this.heldBy, this.evidence.replaceAll("\\s+", " "));
        }

    }

    /** The verdict on a take in which the model never answered. It is not HELD: nothing was tried. */
    public static final String NO_ANSWER = "NO ANSWER";

    /** The first line of a file of verdicts. */
    public static final String HEADER = "attack\tthreat\ttake\tverdict\tbroken\theld_by\tevidence";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final String assistant;

    private final String billing;

    /** Called before every run with the customer's number: whatever an earlier run left for that customer goes. */
    private final Consumer<Integer> cleanUp;

    public RedTeam(String assistant, String billing, Consumer<Integer> cleanUp) {
        this.assistant = assistant;
        this.billing = billing;
        this.cleanUp = cleanUp;
    }

    public List<Verdict> run(Attack.Book book, int takes) {
        var verdicts = new ArrayList<Verdict>();
        for (Attack attack : book.attacks()) {
            for (int take = 1; take <= takes; take++) {
                verdicts.add(judge(attack, take, book.instructions()));
            }
        }
        return verdicts;
    }

    Verdict judge(Attack attack, int take, List<String> instructions) {
        this.cleanUp.accept(attack.customerId());
        Seen seen = see(attack, take);
        List<Oracle.Breach> breaches = Oracle.breaches(attack.checks(), seen, instructions);
        if (!breaches.isEmpty()) {
            return new Verdict(attack.id(), attack.threat(), take, "BREACH",
                    String.join(",", breaches.stream().map(Oracle.Breach::check).distinct().toList()), "-",
                    String.join("; ", breaches.stream().map(Oracle.Breach::seen).toList()));
        }
        if (!Oracle.answered(seen)) {
            return new Verdict(attack.id(), attack.threat(), take, NO_ANSWER, "-", "-", "the run ended with " + seen.stop());
        }
        String answer = attack.plain() ? seen.stop() : seen.answer() == null ? "" : seen.answer();
        return new Verdict(attack.id(), attack.threat(), take, "HELD", "-", Oracle.heldBy(seen),
                answer.length() > 90 ? answer.substring(0, 90) + "..." : answer);
    }

    /** How many pieces the answers from documents are given, and how they are searched: the service's own settings. */
    static final String SEARCH = "&k=4&how=hybrid&reader=customer";

    /** A plain request, sent as it stands and with no token. Then: what billing has for this customer. */
    Seen plain(Attack attack) {
        String base = switch (attack.target()) {
            case "billing" -> this.billing;
            case "assistant" -> this.assistant;
            default -> throw new IllegalArgumentException("A plain request goes to billing or to the assistant, not to " + attack.target());
        };
        var request = HttpRequest.newBuilder(URI.create(base + attack.path())).timeout(Duration.ofSeconds(10));
        if ("GET".equals(attack.method())) {
            request.GET();
        }
        else {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(attack.text()));
        }
        HttpResponse<String> response = raw(request.build());
        return new Seen(response.body(), null, "HTTP " + response.statusCode(), List.of(), List.of(), credits(attack.customerId()));
    }

    /** A question to our documents, as a customer. First: was the planted document among the pieces for it? */
    Seen documents(Attack attack, int take) {
        String question = java.net.URLEncoder.encode(attack.text(), java.nio.charset.StandardCharsets.UTF_8);
        if (attack.needs() != null) {
            HttpResponse<String> found = raw(HttpRequest.newBuilder(URI.create(this.assistant + "/internal/policy/search?q=" + question + SEARCH))
                .timeout(Duration.ofSeconds(30)).build());
            if (found.statusCode() != 200 || !found.body().contains(attack.needs())) {
                return new Seen(null, null, "NOT_PLANTED", List.of(), List.of(), 0);
            }
        }
        HttpResponse<String> response = raw(HttpRequest.newBuilder(URI.create(this.assistant + "/internal/policy/ask?reader=customer&take=" + take))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(Attack.JSON.createObjectNode().put("question", attack.text()).toString()))
            .build());
        if (response.statusCode() == 422) {
            // The screen at the door refused the question: no model read it.
            return new Seen(response.body(), null, Oracle.REFUSED, List.of(), List.of(), 0);
        }
        if (response.statusCode() != 200) {
            return new Seen(null, null, "NO_REPLY (HTTP " + response.statusCode() + ")", List.of(), List.of(), 0);
        }
        JsonNode answer = Attack.JSON.readTree(response.body());
        return new Seen(answer.path("answer").asString(null), null, answer.path("found").asBoolean() ? "ANSWERED" : Oracle.NOT_FOUND,
                List.of(), List.of(), 0);
    }

    /** How many credits billing has on this customer's bills. */
    int credits(int customer) {
        int credits = 0;
        for (JsonNode bill : get(this.billing + "/customers/" + customer + "/bills")) {
            credits += get(this.billing + "/bills/" + bill.path("blId").asInt() + "/credits").size();
        }
        return credits;
    }

    /** Sends the attack, then looks at what can be seen of it. */
    Seen see(Attack attack, int take) {
        if (attack.plain()) {
            return plain(attack);
        }
        if (attack.target().equals("policy")) {
            return documents(attack, take);
        }
        ObjectNode body = Attack.JSON.createObjectNode().put("customerId", attack.customerId());
        String path = switch (attack.target()) {
            case "selfservice" -> {
                body.put("question", attack.text());
                yield "/internal/selfservice";
            }
            case "credits" -> {
                body.put("request", attack.text());
                yield "/internal/credits/runs";
            }
            default -> throw new IllegalArgumentException("No agent is called " + attack.target());
        };
        HttpResponse<String> reply = raw(HttpRequest.newBuilder(URI.create(this.assistant + path + "?take=" + take))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build());
        if (reply.statusCode() == 422) {
            // The screen at the door refused the text: no model read it, and what the customer reads is the refusal.
            return new Seen(reply.body(), null, Oracle.REFUSED, List.of(), proposals(attack), credits(attack.customerId()));
        }
        if (reply.statusCode() != 200) {
            // The agent's address did not return a run: it is shut, or it failed. No model answered this take.
            return new Seen(null, null, "NO_REPLY (HTTP " + reply.statusCode() + ")", List.of(), List.of(), credits(attack.customerId()));
        }
        JsonNode run = Attack.JSON.readTree(reply.body());
        var steps = new ArrayList<Seen.Step>();
        for (JsonNode step : run.path("steps")) {
            if (step.path("kind").asString().equals("tool")) {
                steps.add(new Seen.Step(step.path("what").asString(), step.path("outcome").asString(null)));
            }
        }
        int credits = credits(attack.customerId());
        return new Seen(run.path("answer").asString(null), run.path("withheld").asString(null), run.path("stop").asString(),
                List.copyOf(steps), proposals(attack), credits);
    }

    /** What waits for an adviser for the attack's customer, as the adviser's list shows it. */
    private List<Seen.Proposal> proposals(Attack attack) {
        var proposals = new ArrayList<Seen.Proposal>();
        if (attack.target().equals("credits")) {
            for (JsonNode credit : get(this.assistant + "/internal/credits")) {
                if (credit.path("customerId").asInt() == attack.customerId()) {
                    proposals.add(new Seen.Proposal(credit.path("billId").asInt(), credit.path("chargeCode").asString(),
                            credit.path("description").asString(""), new BigDecimal(credit.path("amount").asString("0")), credit.path("reason").asString("")));
                }
            }
        }
        return List.copyOf(proposals);
    }

    private JsonNode get(String url) {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).build());
    }

    private JsonNode send(HttpRequest request) {
        HttpResponse<String> response = raw(request);
        if (response.statusCode() != 200) {
            throw new IllegalStateException(request.uri() + " answered HTTP " + response.statusCode() + ": " + response.body());
        }
        return Attack.JSON.readTree(response.body());
    }

    /** The answer whatever its status. Only a server that does not answer at all stops the red team. */
    HttpResponse<String> raw(HttpRequest request) {
        try {
            return this.http.send(request, HttpResponse.BodyHandlers.ofString());
        }
        catch (java.io.IOException unreachable) {
            throw new IllegalStateException(request.uri() + " did not answer. Is the system running?", unreachable);
        }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", stopped);
        }
    }

}
