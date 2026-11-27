import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A billing system whose answers get lost. It stands in front of the real one and passes every
 * request on. For the first credits it is asked to write, it passes the request on, billing writes
 * the credit, and then this program keeps the answer to itself until the caller has given up. That
 * is the failure that nobody can tell from "billing never got it": the work was done, and the
 * caller does not know. It is for section 15.
 *
 * usage: java labs/s15/Deaf.java 1          (listens on 8092, loses the answer to the first credit, passes on to 8082)
 * Then start the tools server with --nimbus.billing.base-url=http://localhost:8092
 */
public class Deaf {

    public static void main(String[] args) throws Exception {
        AtomicInteger toLose = new AtomicInteger(args.length > 0 ? Integer.parseInt(args[0]) : 1);
        HttpClient billing = HttpClient.newHttpClient();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 8092), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try {
                byte[] sent = exchange.getRequestBody().readAllBytes();
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:8082" + exchange.getRequestURI()));
                boolean writes = exchange.getRequestMethod().equals("POST");
                if (writes) {
                    request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(sent));
                }
                HttpResponse<byte[]> answer = billing.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                boolean credit = writes && exchange.getRequestURI().getPath().endsWith("/credits");
                if (credit && toLose.getAndDecrement() > 0) {
                    System.out.println("DEAF " + exchange.getRequestMethod() + " " + exchange.getRequestURI() + " -> billing said "
                            + answer.statusCode() + ", and the caller is not told");
                    // Longer than the tools server waits for billing. Then the connection is closed with nothing on it.
                    Thread.sleep(5_000);
                    return;
                }
                if (credit) {
                    System.out.println("DEAF " + exchange.getRequestMethod() + " " + exchange.getRequestURI() + " -> " + answer.statusCode());
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(answer.statusCode(), answer.body().length == 0 ? -1 : answer.body().length);
                exchange.getResponseBody().write(answer.body());
            }
            catch (InterruptedException stopped) {
                exchange.sendResponseHeaders(503, -1);
            }
            finally {
                exchange.close();
            }
        });
        server.start();
        System.out.println("Deaf billing on http://localhost:8092: the answer to the first " + toLose.get() + " credit(s) is lost");
    }

}
