package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.loop.ModelWire;
import mobile.nimbus.assistant.loop.ModelWire.Settings;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What the hand-written loop sends on its route. A route that is not set sends what it sent before. */
class RoutesTest extends ProviderStandIn {

    @Test
    void withoutARouteTheLoopSendsWhatItSentBeforeSection23() {
        JsonNode body = send(Settings.AS_BEFORE);

        assertThat(body.path("reasoning").path("effort").asString()).isEqualTo("low");
        assertThat(body.has("service_tier")).isFalse();
        // Field by field, in the order the recordings of earlier sections were made with: their keys still match.
        assertThat(body.propertyNames()).containsExactly("model", "instructions", "reasoning", "store", "include", "input");
    }

    @Test
    void aRouteSetsTheEffortAndTheTier() {
        JsonNode body = send(new Settings("none", "flex"));

        assertThat(body.path("reasoning").path("effort").asString()).isEqualTo("none");
        assertThat(body.path("service_tier").asString()).isEqualTo("flex");
    }

    static Routes.Route route(String effort, String tier) {
        return new Routes.Route(effort, tier, null);
    }

    /** What the loop sends when the properties hold these routes: through the bean that reads them. */
    JsonNode sentWith(Routes routes) {
        var wire = new ModelWire("http://localhost:" + this.provider.getAddress().getPort() + "/v1", "test-key", "gpt-6-luna",
                Duration.ofSeconds(5));
        new MeterConfig().meteredModel(wire, ObservationRegistry.NOOP, routes).call("Answer briefly.",
                List.of(ModelWire.userMessage("Is my newest bill paid?")), List.of(), Duration.ofSeconds(5));
        return this.sent.get();
    }

    @Test
    void theRouteCalledLoopInThePropertiesIsWhatTheLoopSends() {
        JsonNode set = sentWith(new Routes(Map.of("loop", route("none", "flex"))));
        assertThat(set.path("reasoning").path("effort").asString()).isEqualTo("none");
        assertThat(set.path("service_tier").asString()).isEqualTo("flex");

        // A route of another place changes nothing here, and neither does a route with nothing in it.
        for (Routes routes : List.of(new Routes(Map.of("policy", route("none", "flex"))),
                new Routes(Map.of("loop", route("", ""))), new Routes(Map.of()))) {
            JsonNode asBefore = sentWith(routes);
            assertThat(asBefore.path("reasoning").path("effort").asString()).isEqualTo("low");
            assertThat(asBefore.has("service_tier")).isFalse();
        }
    }

    @Test
    void cacheOffInThePropertiesReachesTheRequest() {
        JsonNode body = sentWith(new Routes(Map.of("loop", new Routes.Route("", "", "off"))));

        assertThat(body.path("prompt_cache_options").path("mode").asString()).isEqualTo("explicit");
    }
}
