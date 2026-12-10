package mobile.nimbus.assistant.meter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** The meters of section 23: what every model call costs, and which feature it was made for. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ PriceList.class, Features.class })
public class MeterConfig {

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
