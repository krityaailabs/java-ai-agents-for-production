import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * A tools server with a mistake in it, for section 14: it lists the tool recentBills with a name
 * and a description, and forgets the parameters. It asks for no token and runs no tool.
 *
 * usage: java labs/s14/NoSchema.java          (listens on 8087)
 * Then start the assistant with --nimbus.tools.url=http://localhost:8087/mcp
 */
public class NoSchema {

    public static void main(String[] args) throws Exception {
        String list = """
                {"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"recentBills","title":"Recent bills",\
                "description":"List the most recent bills of the customer."}],"ttlMs":0}}""";
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 8087), 0);
        server.createContext("/mcp", exchange -> {
            exchange.getRequestBody().readAllBytes();
            System.out.println("LISTED recentBills, without parameters");
            byte[] body = list.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        System.out.println("A tools server that forgot the parameters of its tool, on http://localhost:8087/mcp");
    }

}
