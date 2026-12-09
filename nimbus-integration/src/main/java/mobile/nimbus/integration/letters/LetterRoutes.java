package mobile.nimbus.integration.letters;

import org.apache.camel.builder.RouteBuilder;
import org.springframework.stereotype.Component;

/**
 * The mail gateway writes each customer letter as a text file into the inbox. This route reads
 * each one, chooses a team by the keyword rules, and writes the letter into that team's folder.
 * A letter that was read is moved to the inbox's .done folder.
 */
@Component
public class LetterRoutes extends RouteBuilder {

    @Override
    public void configure() {
        from("file:{{nimbus.letters.inbox}}?include=.*\\.txt&move=.done")
            .routeId("letters")
            .convertBodyTo(String.class)
            .setHeader("team", method(KeywordRules.class, "team"))
            .log("LETTER ${file:name} -> ${header.team} (rules)")
            // Written under a temporary name and renamed: a team never sees half a letter.
            .toD("file:{{nimbus.letters.out}}/${header.team}?tempPrefix=.writing-");
    }
}
