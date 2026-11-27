import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.Executors;

/**
 * A slow billing system for a laptop: it stands in front of the real one, waits, and then passes
 * the request on. Nothing else is changed. It is for section 14, where a tool call must take long
 * enough to be seen.
 *
 * usage: java labs/s14/Slow.java 800          (listens on 8092, waits 800 ms, passes on to 8082)
 * Then start the tools server with --nimbus.billing.base-url=http://localhost:8092
 */
public class Slow {

    public static void main(String[] args) throws Exception {
        long wait = args.length > 0 ? Long.parseLong(args[0]) : 800;
        HttpClient billing = HttpClient.newHttpClient();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 8092), 0);
        // One thread for each request, so that two requests wait at the same time and not in a queue.
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(wait);
                HttpResponse<byte[]> answer = billing.send(
                        HttpRequest.newBuilder(URI.create("http://localhost:8082" + exchange.getRequestURI())).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                System.out.println("SLOW " + exchange.getRequestURI() + " after " + wait + " ms -> " + answer.statusCode());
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
        System.out.println("Slow billing on http://localhost:8092, waiting " + wait + " ms before every answer");
    }

}
