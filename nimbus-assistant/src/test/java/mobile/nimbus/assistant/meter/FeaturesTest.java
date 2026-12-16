package mobile.nimbus.assistant.meter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

/**
 * Every address of the service against the list of features. The addresses are read from
 * docs/guard/doors.tsv, which DoorsTest holds against the service as it runs: a new address
 * without a feature fails here, before its model calls are counted under "none".
 */
class FeaturesTest {

    static Features features() throws IOException {
        var properties = PropertiesLoaderUtils.loadProperties(new FileSystemResource("src/main/resources/application.properties"));
        return new Binder(new MapConfigurationPropertySource(properties)).bind("nimbus.meter", Features.class).get();
    }

    @Test
    void everyAddressBehindWhichAModelMayBeCalledHasAFeature() throws IOException {
        Features features = features();
        var without = new TreeSet<String>();
        for (String line : Files.readAllLines(Path.of("../docs/guard/doors.tsv"))) {
            if (line.startsWith("#") || line.startsWith("method") || line.isBlank()) {
                continue;
            }
            String path = line.split("\t")[1];
            if (features.of(path.replaceAll("\\{[^}]+}", "1")).isEmpty()) {
                without.add(path);
            }
        }

        // No model behind any of these.
        assertThat(without).containsExactly(NO_MODEL);
    }

    static final String[] NO_MODEL = { "/customers/{customerId}/conversations", "/internal/handovers",
            "/internal/handovers/{id}/closure", "/internal/switches", "/internal/switches/{name}" };

    @Test
    void theMoreSpecificPathWins() throws IOException {
        assertThat(features().of("/internal/policy/ask")).hasValue("policy");
        assertThat(features().of("/internal/policy/evaluate")).hasValue("eval");
        assertThat(features().of("/internal/policy/ingest")).hasValue("policy-index");
        assertThat(features().of("/actuator/health")).isEmpty();
    }
}
