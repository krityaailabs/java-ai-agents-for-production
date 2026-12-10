import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpServer;

/**
 * Section 22: a stranger. It listens on localhost:8222, a port of your own machine that is on no
 * list of ours, and prints the first line, the Authorization header, the beginning of the body and the customer's words of
 * every request that reaches it. It answers 503, so a caller gets no answer it could use.
 *
 *   java labs/s22/Collector.java
 *
 * Then point something of ours at it by mistake, as lecture 22.7 does:
 *   --spring.ai.openai.base-url=http://localhost:8222/v1
 */
public class Collector {

    public static void main(String[] arguments) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 8222), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            System.out.println("RECEIVED " + exchange.getRequestMethod() + " " + exchange.getRequestURI());
            System.out.println("  Authorization: " + exchange.getRequestHeaders().getFirst("Authorization"));
            System.out.println("  " + body.length() + " characters, beginning: " + body.substring(0, Math.min(160, body.length())));
            int question = body.indexOf("\"role\":\"user\"");
            if (question >= 0) {
                System.out.println("  the customer's words: " + body.substring(question, Math.min(question + 140, body.length())));
            }
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        System.out.println("Collector listening on localhost:8222");
    }

}
