package mobile.nimbus.tools;

import java.net.URI;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The database password in application.properties is one for a laptop. A server that still uses it
 * has been started without NIMBUS_TOOLS_DB_PASSWORD, so this says so once at start.
 */
@Component
class LaptopPassword {

    private static final Logger log = LoggerFactory.getLogger(LaptopPassword.class);

    static final String DEFAULT = "tools-local";

    private static final Set<String> THIS_MACHINE = Set.of("localhost", "127.0.0.1", "host.docker.internal");

    private final String url;

    private final String password;

    LaptopPassword(@Value("${spring.datasource.url:}") String url, @Value("${spring.datasource.password:}") String password) {
        this.url = url;
        this.password = password;
    }

    @EventListener(ApplicationReadyEvent.class)
    void warnAtStart() {
        warning(this.url, this.password).ifPresent(log::warn);
    }

    /** A sentence when the laptop password is in use for a database that is not on this machine. */
    static Optional<String> warning(String url, String password) {
        if (!DEFAULT.equals(password) || THIS_MACHINE.contains(hostOf(url))) {
            return Optional.empty();
        }
        return Optional.of("The database at " + url + " is read with the password for a laptop. Set NIMBUS_TOOLS_DB_PASSWORD.");
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url.replaceFirst("^jdbc:", "")).getHost();
            return host == null ? "" : host.toLowerCase();
        }
        catch (RuntimeException unreadable) {
            return "";
        }
    }

}
