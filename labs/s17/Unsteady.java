import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.Executors;

/**
 * A billing system that is slow, or that does not answer at all. It stands in front of the real one
 * on port 8092, like the programs of sections 14 and 15, and passes every request on, the writes too.
 * It is for section 17.
 *
 * usage: java labs/s17/Unsteady.java slow 1000   every request waits 1000 ms, then goes to billing on 8082
 *        java labs/s17/Unsteady.java hang        no request is ever answered: billing hangs
 * Then start the tools server with --nimbus.billing.base-url=http://localhost:8092
 */
public class Unsteady {

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "slow";
        long wait = mode.equals("slow") && args.length > 1 ? Long.parseLong(args[1]) : 1_000;
        HttpClient billing = HttpClient.newHttpClient();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 8092), 0);
        // One thread for each request, so that requests wait side by side and not in a queue.
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            String what = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            try {
                byte[] sent = exchange.getRequestBody().readAllBytes();
                if (mode.equals("hang")) {
                    System.out.println(now() + " UNSTEADY " + what + " -> never answered");
                    Thread.sleep(600_000);
                    return;
                }
                Thread.sleep(wait);
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:8082" + exchange.getRequestURI()));
                if (exchange.getRequestMethod().equals("POST")) {
                    request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(sent));
                }
                HttpResponse<byte[]> answer = billing.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                System.out.println(now() + " UNSTEADY " + what + " -> " + answer.statusCode() + " after " + wait + " ms");
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(answer.statusCode(), answer.body().length == 0 ? -1 : answer.body().length);
                exchange.getResponseBody().write(answer.body());
            }
            catch (InterruptedException stopped) {
                exchange.sendResponseHeaders(503, -1);
            }
            catch (java.io.IOException callerGone) {
                // The caller gave up and closed the connection. Billing may have done the work all the same.
                System.out.println(now() + " UNSTEADY " + what + " -> the caller had gone");
            }
            finally {
                exchange.close();
            }
        });
        server.start();
        System.out.println(mode.equals("hang") ? "Unsteady billing on http://localhost:8092: it never answers"
                : "Unsteady billing on http://localhost:8092: every answer after " + wait + " ms");
    }

    private static LocalTime now() {
        return LocalTime.now().truncatedTo(ChronoUnit.MILLIS);
    }

}
