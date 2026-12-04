package mobile.nimbus.assistant.outage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;

/**
 * The network team's service, for the tests: it answers with what the simulator answered when
 * the recordings were made, byte for byte. Those answers are in src/test/resources/outage.
 */
final class NetworkStandIn implements AutoCloseable {

    final List<String> asked = new CopyOnWriteArrayList<>();

    private final HttpServer server;

    private NetworkStandIn(HttpServer server) {
        this.server = server;
    }

    static NetworkStandIn start() {
        try {
            var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            var standIn = new NetworkStandIn(server);
            server.createContext("/towers/", exchange -> {
                String tower = exchange.getRequestURI().getPath().substring("/towers/".length());
                standIn.asked.add(tower);
                byte[] body;
                try (InputStream file = NetworkStandIn.class.getResourceAsStream("/outage/" + tower + ".json")) {
                    body = file == null ? null : file.readAllBytes();
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
                if (body != null) {
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
            return standIn;
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    String url() {
        return "http://localhost:" + this.server.getAddress().getPort();
    }

    static String tower(String id) {
        try (InputStream file = NetworkStandIn.class.getResourceAsStream("/outage/" + id + ".json")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    @Override
    public void close() {
        this.server.stop(0);
    }
}
