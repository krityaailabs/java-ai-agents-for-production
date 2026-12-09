package mobile.nimbus.integration.letters;

import java.util.Map;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The mail gateway writes each customer letter as a text file into the inbox. This route reads
 * each one, chooses a team, and writes the letter into that team's folder. A letter that was read
 * is moved to the inbox's .done folder.
 *
 * Who chooses the team is a setting: the keyword rules the route has always had, or the agent.
 * For a billing letter that names its customer and asks something, the agent also drafts an
 * answer, which goes to the drafts folder for an adviser: inline, while the route waits, or
 * through a queue, from which a worker takes it.
 */
@Component
public class LetterRoutes extends RouteBuilder {

    private final JsonMapper json;

    private final boolean moveFailed;

    private final String drafts;

    private final String sorter;

    public LetterRoutes(JsonMapper json, @Value("${nimbus.letters.when-failed}") String whenFailed,
            @Value("${nimbus.letters.drafts}") String drafts, @Value("${nimbus.letters.sorter}") String sorter) {
        this.json = json;
        this.sorter = switch (sorter) {
            case "rules", "agent" -> sorter;
            default -> throw new IllegalArgumentException("nimbus.letters.sorter is rules or agent, not " + sorter);
        };
        this.drafts = switch (drafts) {
            case "inline" -> "direct:draft";
            case "queue" -> "direct:enqueue";
            default -> throw new IllegalArgumentException("nimbus.letters.drafts is inline or queue, not " + drafts);
        };
        this.moveFailed = switch (whenFailed) {
            case "move" -> true;
            case "retry" -> false;
            default -> throw new IllegalArgumentException("nimbus.letters.when-failed is move or retry, not " + whenFailed);
        };
    }

    @Override
    public void configure() {
        // Without moveFailed, a letter whose exchange failed stays in the inbox and is read again at the next poll.
        from("file:{{nimbus.letters.inbox}}?include=.*\\.txt&move=.done" + (this.moveFailed ? "&moveFailed=.failed" : ""))
            .routeId("letters")
            .convertBodyTo(String.class)
            .setProperty("letter", body())
            .setProperty("letterId", simple("${file:onlyname.noext}"))
            .choice()
                .when(e -> this.sorter.equals("rules"))
                    .setHeader("team", method(KeywordRules.class, "team"))
                    .log("LETTER ${file:name} -> ${header.team} (rules)")
                .otherwise()
                    .to("direct:triage")
                    .log("LETTER ${file:name} -> ${header.team} (agent)")
            .end()
            .filter(e -> e.getProperty("triage") instanceof TriageResult triage && triage.draftable())
                .to(this.drafts)
            .end()
            .setBody(exchangeProperty("letter"))
            // Written under a temporary name and renamed: a team never sees half a letter.
            .toD("file:{{nimbus.letters.out}}/${header.team}?tempPrefix=.writing-");

        // The agent is a service of its own. The route sends it the letter and reads one field of the answer.
        from("direct:triage")
            .routeId("triage")
            .process(e -> e.getMessage().setBody(this.json.writeValueAsString(
                    Map.of("letterId", e.getProperty("letterId"), "text", e.getProperty("letter")))))
            .setHeader(Exchange.HTTP_METHOD, constant("POST"))
            .setHeader(Exchange.CONTENT_TYPE, constant("application/json"))
            .to("http://{{nimbus.letters.assistant}}/internal/letters/triage")
            .process(e -> e.setProperty("triage", this.json.readValue(e.getMessage().getBody(String.class), TriageResult.class).known()))
            .setHeader("team", simple("${exchangeProperty.triage.team}"));

        // The self-service agent answers the letter's question. Its run has a budget of its own, and takes seconds.
        from("direct:draft")
            .routeId("draft")
            .process(e -> {
                TriageResult triage = e.getProperty("triage", TriageResult.class);
                e.getMessage().setBody(this.json.writeValueAsString(
                        Map.of("letterId", triage.letterId(), "customerId", triage.customerId(), "question", triage.question())));
            })
            .setHeader(Exchange.HTTP_METHOD, constant("POST"))
            .setHeader(Exchange.CONTENT_TYPE, constant("application/json"))
            .log("DRAFT ${exchangeProperty.letterId} asked")
            .to("http://{{nimbus.letters.assistant}}/internal/letters/draft")
            .process(e -> e.getMessage().setBody(this.json.readValue(e.getMessage().getBody(String.class), DraftResult.class)
                    .checked(e.getProperty("letterId", String.class)).forTheAdviser()))
            .log("DRAFT ${exchangeProperty.letterId} written")
            .to("file:{{nimbus.letters.out}}/drafts?fileName=${exchangeProperty.letterId}.draft&tempPrefix=.writing-");

        // The same request for a draft, put on a queue. The route does not wait for the agent.
        from("direct:enqueue")
            .routeId("enqueue")
            .process(e -> {
                TriageResult triage = e.getProperty("triage", TriageResult.class);
                e.getMessage().setBody(this.json.writeValueAsString(
                        Map.of("letterId", triage.letterId(), "customerId", triage.customerId(), "question", triage.question())));
            })
            // The letter is done only when the broker has confirmed that it has the message.
            .to("spring-rabbitmq:" + DraftQueue.EXCHANGE + "?routingKey=" + DraftQueue.ROUTING_KEY + "&confirm=enabled")
            .log("DRAFT ${exchangeProperty.letterId} queued");
    }
}
