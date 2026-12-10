package mobile.nimbus.assistant.egress;

import java.net.ProxySelector;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Puts the list of {@link Egress} in place before any bean of this service exists. It has to be
 * that early: an HTTP client of the JDK reads the JVM's proxy selector once, when it is built, and
 * several beans build theirs in their constructors.
 */
@Configuration
public class EgressSetup {

    private static final Logger log = LoggerFactory.getLogger(EgressSetup.class);

    /**
     * Static, so that Spring runs it before it creates the other beans. It reads the list from the
     * environment, because properties are not bound to beans this early.
     */
    @Bean
    static BeanFactoryPostProcessor egressBeforeAnythingElse(Environment environment) {
        return factory -> {
            ProxySelector current = ProxySelector.getDefault();
            // When this context closes, the JVM gets back the selector it had before this context started. A bean
            // that is only registered as a singleton gets no call when the context closes; one registered as
            // disposable does.
            if (factory instanceof DefaultListableBeanFactory beans) {
                beans.registerDisposableBean("egressPutBack", () -> ProxySelector.setDefault(current));
            }
            // Another context in the same JVM (tests start several) may have put its list in place. Ours replaces
            // it, and passes allowed connections to the selector that was there before any list.
            ProxySelector original = current instanceof Egress earlier ? earlier.before() : current;
            if (!environment.getProperty("nimbus.egress.enforce", Boolean.class, true)) {
                ProxySelector.setDefault(original);
                log.warn("EGRESS is not enforced: nimbus.egress.enforce=false");
                return;
            }
            Set<String> allowed = Arrays.stream(environment.getProperty("nimbus.egress.allowed", "").split(","))
                .map(String::strip)
                .filter(entry -> !entry.isEmpty())
                .collect(Collectors.toCollection(java.util.TreeSet::new));
            ProxySelector.setDefault(new Egress(allowed, original));
            log.info("EGRESS allowed: {}", allowed);
        };
    }

}
