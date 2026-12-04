package mobile.nimbus.assistant.outage;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.Budget;
import mobile.nimbus.assistant.loop.Model;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The outage agent. It is the loop of section seven, as the credit agent of section fifteen uses
 * it: with instructions, one tool and a budget of its own, given to the loop's constructor. It has
 * no tool that needs a person's yes, so no run of it ever waits; and it is not written down at
 * every step as the credit runs of section seventeen are: a run is a few seconds of reading, and
 * the incident's claim is its lease. A worker that dies has the incident assessed again. What the
 * model answers is checked here, field by field, against what the tool returned in the same run.
 */
@Component
public class OutageAgent {

    private static final Logger log = LoggerFactory.getLogger(OutageAgent.class);

    static final String INSTRUCTIONS = """
            You assess an outage of the Nimbus Mobile network for the team that texts the customers who are affected. \
            You are told which tower lost its lines, how many, and when. Look the tower up with the tool, and every tower \
            that the tool names as a neighbour that is down. Then reply with one JSON object and nothing else, with three \
            fields. kind: PLANNED_WORK if the tower has planned work that covers the time of the outage, FAULT if it has \
            not and the field note names a fault, otherwise UNKNOWN. towers: the ids of every tower that is down in this \
            outage, the one you were told about first. etaMinutes: the engineers' estimate in the field note, in minutes, \
            or null if the note gives none. Never give an estimate that the field note does not state.""";

    /**
     * The same, with one more sentence. Without it, the model left out the estimate of a note
     * that says "three hours" in two of three runs: see lecture eight of this section.
     */
    static final String INSTRUCTIONS_V2 = INSTRUCTIONS + " An estimate in the note may be written in words or in "
            + "hours: three hours is 180 minutes.";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Map<String, Integer> NUMBER_WORDS = Map.ofEntries(Map.entry("one", 1), Map.entry("two", 2),
            Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7),
            Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11), Map.entry("twelve", 12));

    private static final Pattern HOURS = Pattern.compile("(?i)\\b([0-9]+|[a-z]+) hours?\\b");

    private static final Pattern MINUTES = Pattern.compile("(?i)\\b([0-9]+) minutes?\\b");

    private final Model model;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final String networkUrl;

    private final Budget budget;

    private final String instructions;

    public OutageAgent(Model model, @Value("${nimbus.outage.network-url:http://localhost:8094}") String networkUrl,
            @Value("${nimbus.outage.instructions:v2}") String version,
            @Value("${nimbus.outage.max-steps:4}") int maxSteps, @Value("${nimbus.outage.max-tokens:8000}") int maxTokens,
            @Value("${nimbus.outage.max-duration:30s}") Duration maxDuration) {
        this.model = model;
        this.networkUrl = networkUrl;
        this.budget = new Budget(maxSteps, maxTokens, maxDuration, true, 0);
        this.instructions = version.equals("v1") ? INSTRUCTIONS : INSTRUCTIONS_V2;
    }

    /**
     * @param tower the tower of the incident
     * @param lines how many lines lost it
     * @param from the first event of the incident, and to the last one
     */
    public Assessment assess(String tower, int lines, Instant from, Instant to) {
        var tool = new TowerTool(this.http, this.networkUrl);
        // A loop for each run: the tool remembers what it returned in this run, and the checks below read that.
        // No hosts for links, the tools of one reply at once, our instructions, and no place to wait: nothing here waits.
        var loop = new AgentLoop(this.model, List.of(tool), this.budget, Set.of(), true, this.instructions, null);
        String question = "Tower %s: %d lines lost it between %s and %s.".formatted(tower, lines, from, to);
        // There is no customer behind this run. The loop's customer number is not used by this tool.
        Run run = loop.run(0, question);
        var doubts = new ArrayList<String>();
        JsonNode answer = run.stop() == StopReason.ANSWERED ? read(run.answer(), doubts) : null;
        if (answer == null && doubts.isEmpty()) {
            doubts.add("The run ended without an answer: " + run.stop() + ".");
        }
        Assessment assessment = answer == null ? unknown(tower, tool, doubts, run) : check(answer, tower, from, tool, doubts, run);
        log.info("OUTAGE assessed {}: {} {} eta {} doubts {} after {} model calls, {} tokens, {} ms", tower, assessment.kind(),
                assessment.towers(), assessment.etaMinutes(), assessment.doubts(), run.modelCalls(),
                run.inputTokens() + run.outputTokens(), run.millis());
        return assessment;
    }

    private static JsonNode read(String text, List<String> doubts) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        try {
            JsonNode node = start < 0 || end < start ? null : JSON.readTree(text.substring(start, end + 1));
            if (node != null && node.isObject()) {
                return node;
            }
        }
        catch (RuntimeException notJson) {
            // Said below.
        }
        doubts.add("The answer was not one JSON object.");
        return null;
    }

    /** Every field of the answer must be something the tool returned in this run. */
    private Assessment check(JsonNode answer, String tower, Instant from, TowerTool tool, List<String> doubts, Run run) {
        var towers = new ArrayList<String>();
        towers.add(tower);
        for (JsonNode one : answer.path("towers")) {
            String id = one.asString("");
            if (towers.contains(id)) {
                continue;
            }
            if (tool.seen(id) == null) {
                doubts.add("The answer names " + id + ", which the tool did not return.");
            }
            else {
                towers.add(id);
            }
        }
        JsonNode own = tool.seen(tower);
        if (own == null) {
            doubts.add("The model never looked the tower up.");
            return unknown(tower, tool, doubts, run);
        }
        String kind = answer.path("kind").asString("UNKNOWN");
        String plannedUntil = null;
        if (kind.equals("PLANNED_WORK")) {
            JsonNode work = own.path("plannedWork");
            if (work.isObject() && covers(work, from)) {
                plannedUntil = work.path("until").asString();
            }
            else {
                doubts.add("The answer says planned work, and no planned work of the tower covers " + from + ".");
                kind = "UNKNOWN";
            }
        }
        else if (!kind.equals("FAULT") && !kind.equals("UNKNOWN")) {
            doubts.add("The answer has a kind that does not exist: " + kind + ".");
            kind = "UNKNOWN";
        }
        Integer given = answer.path("etaMinutes").isNumber() ? answer.path("etaMinutes").asInt() : null;
        Integer eta = given;
        if (given != null && towers.stream().noneMatch(id -> stated(tool.seen(id).path("fieldNote").asString(""), given))) {
            doubts.add("The answer has an estimate of " + given + " minutes, which no field note states.");
            eta = null;
        }
        return new Assessment(kind, List.copyOf(towers), areas(towers, tool), eta, plannedUntil, List.copyOf(doubts),
                run.stop().name(), run.modelCalls(), run.toolCalls(), run.inputTokens(), run.outputTokens(), run.millis());
    }

    private Assessment unknown(String tower, TowerTool tool, List<String> doubts, Run run) {
        return new Assessment("UNKNOWN", List.of(tower), tool.seen(tower) == null ? List.of() : areas(List.of(tower), tool), null,
                null, List.copyOf(doubts), run.stop().name(), run.modelCalls(), run.toolCalls(), run.inputTokens(),
                run.outputTokens(), run.millis());
    }

    private static List<String> areas(List<String> towers, TowerTool tool) {
        return towers.stream().map(id -> tool.seen(id).path("area").asString()).toList();
    }

    private static boolean covers(JsonNode work, Instant moment) {
        try {
            return !moment.isBefore(Instant.parse(work.path("from").asString()))
                    && moment.isBefore(Instant.parse(work.path("until").asString()));
        }
        catch (RuntimeException unreadable) {
            return false;
        }
    }

    /** True when the note states this estimate: as hours, in digits or in words, or as minutes in digits. */
    static boolean stated(String note, int minutes) {
        var hours = HOURS.matcher(note);
        while (hours.find()) {
            String number = hours.group(1).toLowerCase(Locale.ROOT);
            Integer value = number.chars().allMatch(Character::isDigit) ? Integer.valueOf(number) : NUMBER_WORDS.get(number);
            if (value != null && value * 60 == minutes) {
                return true;
            }
        }
        var inMinutes = MINUTES.matcher(note);
        while (inMinutes.find()) {
            if (Integer.parseInt(inMinutes.group(1)) == minutes) {
                return true;
            }
        }
        return false;
    }
}
