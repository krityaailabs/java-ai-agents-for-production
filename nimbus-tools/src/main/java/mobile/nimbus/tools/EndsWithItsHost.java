package mobile.nimbus.tools;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Over stdio this server belongs to the process that started it. When that process is gone,
 * crashed or not, nobody will ever write to our standard input again, so this one ends too.
 */
@Component
@Profile("stdio")
@ConditionalOnProperty(name = "nimbus.tools.end-with-host", havingValue = "true", matchIfMissing = true)
class EndsWithItsHost {

    EndsWithItsHost() {
        ProcessHandle.current().parent().ifPresent(host -> host.onExit().thenRun(() -> System.exit(0)));
    }

}
