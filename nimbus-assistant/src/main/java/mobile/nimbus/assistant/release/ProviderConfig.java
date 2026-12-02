package mobile.nimbus.assistant.release;

import java.time.Clock;
import java.time.Duration;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What this service knows about the provider, and the gate in front of it on every ChatClient. */
@Configuration(proxyBeanMethods = false)
public class ProviderConfig {

    @Bean
    Provider provider(@Value("${nimbus.provider.skip-for:30s}") Duration skipFor) {
        return new Provider(Clock.systemUTC(), skipFor);
    }

    @Bean
    ProviderGate providerGate(Provider provider, MeterRegistry meters) {
        return new ProviderGate(provider, meters);
    }

    /** Every ChatClient of this service gets the gate. A call that names no feature passes it untouched. */
    @Bean
    ChatClientCustomizer gateForNamedCalls(ProviderGate gate) {
        return builder -> builder.defaultAdvisors(gate);
    }
}
