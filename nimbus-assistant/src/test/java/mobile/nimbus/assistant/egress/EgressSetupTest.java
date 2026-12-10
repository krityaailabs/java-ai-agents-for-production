package mobile.nimbus.assistant.egress;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ProxySelector;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * The list is put in place when a context starts, and the JVM gets its own selector back when the
 * context closes. With nimbus.egress.enforce=false there is no list at all. Only this one class of
 * the service is started here, so nothing else touches the JVM's selector meanwhile.
 */
class EgressSetupTest {

    static AnnotationConfigApplicationContext started(Map<String, Object> properties) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
        context.register(EgressSetup.class);
        context.refresh();
        return context;
    }

    @Test
    void theListIsInPlaceWhileTheContextRunsAndGoneWhenItCloses() {
        ProxySelector before = ProxySelector.getDefault();
        try (var context = started(Map.of("nimbus.egress.allowed", "localhost:9000"))) {
            assertThat(ProxySelector.getDefault()).isInstanceOf(Egress.class);
        }
        assertThat(ProxySelector.getDefault()).isSameAs(before);
    }

    @Test
    void withEnforceFalseThereIsNoList() {
        ProxySelector before = ProxySelector.getDefault();
        try (var context = started(Map.of("nimbus.egress.enforce", "false"))) {
            assertThat(ProxySelector.getDefault()).isNotInstanceOf(Egress.class);
        }
        assertThat(ProxySelector.getDefault()).isSameAs(before);
    }

}
