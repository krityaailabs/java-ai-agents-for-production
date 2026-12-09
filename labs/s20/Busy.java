import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.LocalTime;

/**
 * A service that is too busy: it answers every request with 503, and prints each one it gets.
 * Start it from the repository root with
 *   java labs/s20/Busy.java 8097
 * and point the integration service at it with --nimbus.letters.assistant=localhost:8097
 */
public class Busy {

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args.length > 0 ? args[0] : "8097");
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            System.out.println(LocalTime.now().withNano(LocalTime.now().getNano() / 1_000_000 * 1_000_000) + "  "
                    + exchange.getRequestMethod() + " " + exchange.getRequestURI() + "  -> 503");
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        System.out.println("Busy on port " + port);
    }
}
