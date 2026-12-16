package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.DurationStyle;

/**
 * Three time limits that belong to two services and have to fit inside each other: the tools
 * server waits for the provisioning platform, this host waits for the tools server, and a run
 * has a time for everything. Each is a line in a properties file that somebody may change
 * without looking at the other two. This test looks at all three.
 */
class TheLimitsFitTest {

    private static Duration of(Properties properties, String key) {
        return DurationStyle.detectAndParse(properties.getProperty(key));
    }

    private static Properties classpath(String file) throws Exception {
        Properties properties = new Properties();
        try (InputStream in = TheLimitsFitTest.class.getResourceAsStream(file)) {
            properties.load(in);
        }
        return properties;
    }

    @Test
    void whoeverWaitsForTheLineToolWaitsLongerThanTheLineToolWaitsItself() throws Exception {
        Properties toolsServer = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("..", "nimbus-tools", "src", "main", "resources", "application.properties"))) {
            toolsServer.load(in);
        }
        Duration thePlatformMayTake = of(toolsServer, "nimbus.lines.deadline");
        Duration thisHostWaits = of(classpath("/application-lines.properties"), "nimbus.tools.timeouts.lineStatus");
        Duration aRunMayTake = of(classpath("/application.properties"), "nimbus.loop.max-duration");

        assertThat(thisHostWaits).as("the host gives up before the tools server does").isGreaterThan(thePlatformMayTake);
        assertThat(aRunMayTake).as("a run has no time for one call of the line tool").isGreaterThan(thisHostWaits);
    }

}
