package mobile.nimbus.assistant.meter;

import java.util.Map;
import java.util.Optional;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where each kind of model call goes, and how. A route is one place in our code that calls the
 * model: the hand-written loop, the answers from our rules. Each can have its own reasoning
 * effort and service tier, chosen by measuring what an answer that passes costs on that route.
 * A route that is not configured sends exactly what it sent before section 23.
 *
 * @param routes the settings of each route, by its name
 */
@ConfigurationProperties("nimbus")
public record Routes(Map<String, Route> routes) {

    /**
     * @param effort the reasoning effort: none, low, medium, high, xhigh, max. Empty for the provider's default
     * @param tier the service tier: flex costs half. Empty for the standard tier
     * @param cache implicit: the provider caches what it likes and charges for every write. off: no
     *        cache breakpoint, so no write and no read. Empty for implicit
     */
    public record Route(String effort, String tier, String cache) {

        public boolean cacheOff() {
            return "off".equals(this.cache);
        }
    }

    public Routes {
        routes = routes == null ? Map.of() : Map.copyOf(routes);
    }

    public Optional<Route> of(String name) {
        return Optional.ofNullable(this.routes.get(name));
    }

    public static String orNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
