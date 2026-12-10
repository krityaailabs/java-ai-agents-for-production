package mobile.nimbus.assistant.meter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire;
import mobile.nimbus.assistant.loop.ModelWire.Settings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** The meters of section 23: what every model call costs, and which feature it was made for. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ PriceList.class, Features.class, Routes.class })
public class MeterConfig {

    /**
     * The model of every hand-written loop, observed, and sent the way the route called loop says.
     * The switch of section 21 calls this one, and every class that asks for a {@link Model} gets
     * the switch, so no loop has to change.
     */
    @Bean
    Model meteredModel(ModelWire wire, ObservationRegistry observations, Routes routes) {
        Settings settings = routes.of("loop")
            .map(route -> new Settings(route.effort() == null || route.effort().isBlank() ? Settings.AS_BEFORE.effort() : route.effort(),
                    Routes.orNull(route.tier()), route.cacheOff()))
            .orElse(Settings.AS_BEFORE);
        return new MeteredModel(wire, observations, settings);
    }

    @Bean
    CostFilter costFilter(PriceList prices) {
        return new CostFilter(prices);
    }

    @Bean
    ModelMeter modelMeter(MeterRegistry meters) {
        return new ModelMeter(meters);
    }

    @Bean
    TaskMeter taskMeter(MeterRegistry meters) {
        return new TaskMeter(meters);
    }

    @Bean
    FilterRegistrationBean<TaskFilter> taskFilter(Features features, ObservationRegistry observations) {
        Tasks.use(observations);
        var registration = new FilterRegistrationBean<>(new TaskFilter(features, observations));
        // Right after the server's own observation of the request, before security: a refused request is a task too.
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        return registration;
    }
}
