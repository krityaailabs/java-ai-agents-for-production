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
 */
@Component
public class LetterRoutes extends RouteBuilder {

    private final JsonMapper json;

    private final String sorter;

    public LetterRoutes(JsonMapper json, @Value("${nimbus.letters.sorter}") String sorter) {
        this.json = json;
        this.sorter = switch (sorter) {
            case "rules", "agent" -> sorter;
            default -> throw new IllegalArgumentException("nimbus.letters.sorter is rules or agent, not " + sorter);
        };
    }

    @Override
    public void configure() {
        from("file:{{nimbus.letters.inbox}}?include=.*\\.txt&move=.done")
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
    }
}
