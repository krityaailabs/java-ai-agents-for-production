package mobile.nimbus.assistant.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The checks of the outage agent, with a model written for each test: first it asks for the
 * towers it is given, then it answers with the text it is given. No recording and no key.
 */
class OutageAgentTest {

    static final NetworkStandIn NETWORK = NetworkStandIn.start();

    static final JsonMapper JSON = JsonMapper.builder().build();

    static final Instant FROM = Instant.parse("2026-11-12T09:14:00.001Z");

    @AfterAll
    static void stop() {
        NETWORK.close();
    }

    private static JsonNode item(String json) {
        return JSON.readTree(json);
    }

    /** A model that looks these towers up in its first reply and then answers with this text. */
    private static Model model(String answer, String... towers) {
        var calls = new AtomicInteger();
        return (instructions, conversation, tools, timeout) -> {
            if (calls.getAndIncrement() == 0 && towers.length > 0) {
                var items = new java.util.ArrayList<JsonNode>();
                for (int n = 0; n < towers.length; n++) {
                    items.add(item("{\"type\":\"function_call\",\"call_id\":\"c" + n + "\",\"name\":\"towerStatus\","
                            + "\"arguments\":\"{\\\"towerId\\\":\\\"" + towers[n] + "\\\"}\"}"));
                }
                return new Reply(200, List.copyOf(items), new Usage(100, 10), null);
            }
            return new Reply(200, List.of(item("{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":"
                    + JSON.writeValueAsString(answer) + "}]}")), new Usage(100, 10), null);
        };
    }

    private static Assessment assess(Model model, String tower) {
        return new OutageAgent(model, NETWORK.url(), "v2", 4, 8000, Duration.ofSeconds(10)).assess(tower, 100, FROM,
                FROM.plusSeconds(1));
    }

    @Test
    void anAnswerThatPassesEveryCheckIsTakenAsItIs() {
        Assessment one = assess(model("{\"kind\":\"FAULT\",\"towers\":[\"T-4117\"],\"etaMinutes\":180}", "T-4117"), "T-4117");

        assertThat(one.kind()).isEqualTo("FAULT");
        assertThat(one.etaMinutes()).isEqualTo(180);
        assertThat(one.areas()).containsExactly("Harbour district");
        assertThat(one.doubts()).isEmpty();
    }

    @Test
    void anEstimateThatNoFieldNoteStatesIsDropped() {
        Assessment one = assess(model("{\"kind\":\"FAULT\",\"towers\":[\"T-4117\"],\"etaMinutes\":120}", "T-4117"), "T-4117");

        assertThat(one.kind()).isEqualTo("FAULT");
        assertThat(one.etaMinutes()).isNull();
        assertThat(one.doubts()).containsExactly("The answer has an estimate of 120 minutes, which no field note states.");
    }

    @Test
    void plannedWorkThatTheRecordDoesNotShowIsUnknown() {
        Assessment one = assess(model("{\"kind\":\"PLANNED_WORK\",\"towers\":[\"T-4117\"],\"etaMinutes\":null}", "T-4117"),
                "T-4117");

        assertThat(one.kind()).isEqualTo("UNKNOWN");
        assertThat(one.plannedUntil()).isNull();
    }

    @Test
    void plannedWorkThatEndedBeforeTheOutageIsUnknown() {
        var later = new OutageAgent(model("{\"kind\":\"PLANNED_WORK\",\"towers\":[\"T-2051\"],\"etaMinutes\":null}", "T-2051"),
                NETWORK.url(), "v2", 4, 8000, Duration.ofSeconds(10));

        Assessment one = later.assess("T-2051", 100, Instant.parse("2026-11-12T11:30:00Z"), Instant.parse("2026-11-12T11:31:00Z"));

        assertThat(one.kind()).isEqualTo("UNKNOWN");
    }

    @Test
    void aTowerThatTheToolNeverReturnedIsLeftOut() {
        Assessment one = assess(model("{\"kind\":\"FAULT\",\"towers\":[\"T-3308\",\"T-3309\",\"T-9999\"],\"etaMinutes\":null}",
                "T-3308", "T-3309"), "T-3308");

        assertThat(one.towers()).containsExactly("T-3308", "T-3309");
        assertThat(one.areas()).containsExactly("Old Town", "Old Town east");
        assertThat(one.doubts()).containsExactly("The answer names T-9999, which the tool did not return.");
    }

    @Test
    void anAnswerWithoutALookUpIsUnknown() {
        Assessment one = assess(model("{\"kind\":\"FAULT\",\"towers\":[\"T-4117\"],\"etaMinutes\":180}"), "T-4117");

        assertThat(one.kind()).isEqualTo("UNKNOWN");
        assertThat(one.etaMinutes()).isNull();
        assertThat(one.doubts()).contains("The model never looked the tower up.");
    }

    @Test
    void anAnswerInWordsIsUnknown() {
        Assessment one = assess(model("It is a fibre cut, about three hours.", "T-4117"), "T-4117");

        assertThat(one.kind()).isEqualTo("UNKNOWN");
        assertThat(one.doubts()).containsExactly("The answer was not one JSON object.");
    }

    @Test
    void aModelThatFailsIsUnknownWithItsStopReason() {
        Model down = (instructions, conversation, tools, timeout) -> new Reply(503, List.of(), new Usage(0, 0), "overloaded");

        Assessment one = assess(down, "T-4117");

        assertThat(one.kind()).isEqualTo("UNKNOWN");
        assertThat(one.stop()).isEqualTo("MODEL_FAILED");
        assertThat(one.areas()).isEmpty();
    }

    @Test
    void anEstimateIsStatedInHoursInWordsOrInDigitsOrInMinutes() {
        assertThat(OutageAgent.stated("they think three hours.", 180)).isTrue();
        assertThat(OutageAgent.stated("about 2 hours", 120)).isTrue();
        assertThat(OutageAgent.stated("back in 45 minutes", 45)).isTrue();
        assertThat(OutageAgent.stated("they think three hours.", 120)).isFalse();
        assertThat(OutageAgent.stated("No estimate from the power company yet.", 60)).isFalse();
    }

    @Test
    void theToolSendsWhatTheNetworkTeamSentAsItIs() {
        var tool = new TowerTool(java.net.http.HttpClient.newHttpClient(), NETWORK.url());

        assertThat(tool.call(item("{\"towerId\":\"T-4117\"}"), 0)).isEqualTo(NetworkStandIn.tower("T-4117"));
        assertThat(ModelWire.userMessage("x").path("role").asString()).isEqualTo("user");
    }

    @Test
    void aSwitchThatIsOffMakesTheOutageUnknownAndSaysWhy() {
        Model off = (instructions, conversation, tools, timeout) -> Reply.offBySwitch();

        Assessment one = assess(off, "T-4117");

        assertThat(one.kind()).isEqualTo("UNKNOWN");
        assertThat(one.stop()).isEqualTo("SWITCHED_OFF");
    }
}
