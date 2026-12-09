package mobile.nimbus.integration.letters;

import java.time.Duration;
import java.util.Map;

import org.apache.camel.Exchange;
import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.model.ProcessorDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The mail gateway writes each customer letter as a text file into the inbox. This route reads
 * each one, chooses a team, and writes the letter into that team's folder. A letter that was read
 * is moved to the inbox's .done folder.
 *
 * Who chooses the team is a setting: the keyword rules the route has always had, the agent, or
 * the rules first and the agent for every letter that they cannot be sure of.
 * For a billing letter that names its customer and asks something, the agent also drafts an
 * answer, which goes to the drafts folder for an adviser: inline, while the route waits, or
 * through a queue, from which a worker takes it.
 *
 * When the agent's service could not be reached or was busy, the route asks it again, a few
 * times, with waits that grow (lecture 17.4); when that keeps happening, it stops reading the
 * inbox for a while (lecture 17.5).
 */
@Component
@Profile("!window")
public class LetterRoutes extends RouteBuilder {

    private final JsonMapper json;

    private final boolean moveFailed;

    private final String drafts;

    private final String sorter;

    private final int redeliveries;

    private final int stopReadingAfter;

    private final Duration stopReadingFor;

    private final boolean rulesWhenNoAnswer;

    public LetterRoutes(JsonMapper json, @Value("${nimbus.letters.when-failed}") String whenFailed,
            @Value("${nimbus.letters.drafts}") String drafts, @Value("${nimbus.letters.sorter}") String sorter,
            @Value("${nimbus.letters.redeliveries}") int redeliveries, @Value("${nimbus.letters.stop-reading-after}") int stopReadingAfter,
            @Value("${nimbus.letters.stop-reading-for}") Duration stopReadingFor,
            @Value("${nimbus.letters.no-answer:fail}") String noAnswer) {
        this.json = json;
        this.rulesWhenNoAnswer = switch (noAnswer) {
            case "rules" -> true;
            case "fail" -> false;
            default -> throw new IllegalArgumentException("nimbus.letters.no-answer is fail or rules, not " + noAnswer);
        };
        this.redeliveries = redeliveries;
        this.stopReadingAfter = stopReadingAfter;
        this.stopReadingFor = stopReadingFor;
        this.sorter = switch (sorter) {
            case "rules", "agent", "rules-first" -> sorter;
            default -> throw new IllegalArgumentException("nimbus.letters.sorter is rules, agent or rules-first, not " + sorter);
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
        // Asked again only when nothing was started, at this one layer, with waits of about 1 s, 2 s, ...
        // spread at random. Any other failure, a timeout among them, fails the letter at once.
        onException(Exception.class)
            .onWhen(e -> NotStarted.test(e.getException()))
            .maximumRedeliveries(this.redeliveries)
            .redeliveryDelay(1000).useExponentialBackOff().backOffMultiplier(2).useCollisionAvoidance()
            .retryAttemptedLogLevel(LoggingLevel.WARN);

        // Without moveFailed, a letter whose exchange failed stays in the inbox and is read again at the next poll.
        String inbox = "file:{{nimbus.letters.inbox}}?include=.*\\.txt&move=.done" + (this.moveFailed ? "&moveFailed=.failed" : "");
        if (this.stopReadingAfter > 0) {
            // A poll that has found twenty letters goes through all twenty, whatever a policy says meanwhile.
            // So the route takes one letter at a poll, and polls again at once while it finds one.
            inbox += "&maxMessagesPerPoll=1" + (this.moveFailed ? "&greedy=true" : "");
        }
        var letters = from(inbox);
        if (this.stopReadingAfter > 0) {
            letters.routePolicy(new StopReading(this.stopReadingAfter, this.stopReadingFor));
        }
        letters
            .routeId("letters")
            .convertBodyTo(String.class)
            .setProperty("letter", body())
            .setProperty("letterId", simple("${file:onlyname.noext}"))
            .choice()
                .when(e -> this.sorter.equals("rules"))
                    .setHeader("team", method(KeywordRules.class, "team"))
                    .log("LETTER ${file:name} -> ${header.team} (rules)")
                .when(e -> this.sorter.equals("rules-first") && !KeywordRules.sureTeam(e.getMessage().getBody(String.class)).isEmpty())
                    .setHeader("team", method(KeywordRules.class, "sureTeam"))
                    .log("LETTER ${file:name} -> ${header.team} (rules, sure)")
                .otherwise()
                    .setProperty("sortedBy", constant("agent"))
                    .to("direct:triage")
                    .log("LETTER ${file:name} -> ${header.team} (${exchangeProperty.sortedBy})")
            .end()
            .filter(e -> e.getProperty("triage") instanceof TriageResult triage && triage.draftable())
                .to(this.drafts)
            .end()
            .setBody(exchangeProperty("letter"))
            // Written under a temporary name and renamed: a team never sees half a letter.
            .toD("file:{{nimbus.letters.out}}/${header.team}?tempPrefix=.writing-");

        // Lab solution: with nimbus.letters.no-answer=rules, an agent that fails or is late does not stop the
        // letter. The rules choose, as they did before the agent, and the letter gets no draft, because
        // there is no triage to draft from. Inside a doTry, Camel's error handler does not act: the
        // agent is asked once, and nothing is redelivered. (A route called from inside a doTry has its
        // error handler again, so the steps stay in this route.)
        var triageRoute = from("direct:triage").routeId("triage");
        if (this.rulesWhenNoAnswer) {
            askTheAgent(triageRoute.doTry())
                .doCatch(Exception.class)
                    .setProperty("sortedBy", constant("rules, the agent did not answer"))
                    // The body is the request to the agent here; the rules must read the letter.
                    .setBody(exchangeProperty("letter"))
                    .setHeader("team", method(KeywordRules.class, "team"))
                    .log(LoggingLevel.WARN, "LETTER ${exchangeProperty.letterId}: no answer from the agent (${exception.class.simpleName}), the rules chose ${header.team}")
                .end();
        }
        else {
            askTheAgent(triageRoute);
        }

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

    /** The agent is a service of its own. The route sends it the letter and reads one field of the answer. */
    private <T extends ProcessorDefinition<T>> T askTheAgent(T steps) {
        return steps
            .process(e -> e.getMessage().setBody(this.json.writeValueAsString(
                    Map.of("letterId", e.getProperty("letterId"), "text", e.getProperty("letter")))))
            .setHeader(Exchange.HTTP_METHOD, constant("POST"))
            .setHeader(Exchange.CONTENT_TYPE, constant("application/json"))
            .to("http://{{nimbus.letters.assistant}}/internal/letters/triage")
            .process(e -> e.setProperty("triage", this.json.readValue(e.getMessage().getBody(String.class), TriageResult.class).known()))
            .setHeader("team", simple("${exchangeProperty.triage.team}"));
    }
}
