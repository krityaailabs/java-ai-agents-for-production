package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.ModelWire.Settings;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The provider's cache, switched off for a route: no breakpoint, so no write and no read. */
class CacheRouteTest extends ProviderStandIn {

    @Test
    void aRouteWithTheCacheOffAsksForExplicitBreakpointsAndPlacesNone() {
        JsonNode body = send(new Settings("low", null, true));

        assertThat(body.path("prompt_cache_options").path("mode").asString()).isEqualTo("explicit");
        assertThat(body.toString()).doesNotContain("prompt_cache_breakpoint");
    }

    @Test
    void withoutARouteNothingIsSaidAboutTheCache() {
        assertThat(send(Settings.AS_BEFORE).has("prompt_cache_options")).isFalse();
    }
}
