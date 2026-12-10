package mobile.nimbus.assistant.egress;

import java.io.IOException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where this service may connect. The HTTP client of the JDK, plain sockets and the HTTP client of
 * the provider's SDK ask the JVM's proxy selector before they connect, and this is that selector: a
 * destination that is not on the list is refused before a connection is made. For an HTTP client the
 * name has not been looked up yet; a plain socket has usually looked it up already. The first
 * connection to each destination on the list is logged, so the log of a run says where the service went.
 *
 * It is a seatbelt, not a wall. Code that opens a connection without asking the selector is not
 * stopped here: a client built with a proxy setting of its own, or an HTTP client that never asks,
 * as Reactor Netty does (which is why this service has Spring Boot build its RestClient on the JDK's
 * client). The network is the wall.
 */
public final class Egress extends ProxySelector {

    private static final Logger log = LoggerFactory.getLogger(Egress.class);

    /** A destination was refused. The request it belonged to never left. */
    public static final class Refused extends IllegalArgumentException {

        Refused(String destination) {
            super("EGRESS refused " + destination + ": it is not on the list in nimbus.egress.allowed");
        }

    }

    /** Entries of the list: "host" for any port of that host, or "host:port". */
    private final Set<String> allowed;

    /** The selector that was there before: it decides how an allowed destination is reached. */
    private final ProxySelector before;

    private final Set<String> seen = ConcurrentHashMap.newKeySet();

    Egress(Set<String> allowed, ProxySelector before) {
        this.allowed = allowed.stream().map(entry -> unbracketed(entry.strip().toLowerCase(Locale.ROOT))).filter(entry -> !entry.isEmpty())
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        this.before = before;
    }

    @Override
    public List<Proxy> select(URI uri) {
        String destination = destination(uri);
        String host = destination.substring(0, destination.lastIndexOf(':'));
        if (!this.allowed.contains(destination) && !this.allowed.contains(host)) {
            log.warn("EGRESS refused {} ({}): not on the list", destination, uri.getScheme());
            throw new Refused(destination);
        }
        if (this.seen.add(destination)) {
            log.info("EGRESS first connection to {}", destination);
        }
        return this.before == null ? List.of(Proxy.NO_PROXY) : this.before.select(uri);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress address, IOException failure) {
        if (this.before != null) {
            this.before.connectFailed(uri, address, failure);
        }
    }

    /** host:port, in small letters, with the port that the scheme implies when none is written. */
    static String destination(URI uri) {
        // A name the URI class cannot read as a host (one with an underscore, say) gets its authority, without
        // anything before an @, which can be a user and a password. It is refused like any other stranger.
        String host = uri.getHost() != null ? uri.getHost()
                : String.valueOf(uri.getAuthority()).replaceFirst("^.*@", "").replaceFirst(":[0-9]+$", "");
        host = unbracketed(host);
        int port = uri.getPort();
        if (port < 0) {
            port = switch (uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT)) {
                case "https", "wss" -> 443;
                case "http", "ws" -> 80;
                default -> -1;
            };
        }
        return host.toLowerCase(Locale.ROOT) + ":" + port;
    }

    /** An IPv6 address as it is written on the list: without the brackets that a URI puts round it. */
    static String unbracketed(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    /** The selector that was there before this one, which decides how an allowed destination is reached. */
    ProxySelector before() {
        return this.before;
    }

    /** The destinations that were reached so far, for a test or a person. */
    public Set<String> seen() {
        return Set.copyOf(this.seen);
    }

}
