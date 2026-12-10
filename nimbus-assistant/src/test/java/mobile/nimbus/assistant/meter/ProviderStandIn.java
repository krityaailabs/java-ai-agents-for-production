package mobile.nimbus.assistant.meter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A provider on a free port that keeps what it was sent, and answers with a real recorded answer. */
abstract class ProviderStandIn {

    static final JsonMapper JSON = JsonMapper.builder().build();

    HttpServer provider;

    final AtomicReference<JsonNode> sent = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        String body = JSON.readTree(Files.readString(MeteredModelTest.RECORDED)).path("response").path("body").toString();
        this.provider = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        this.provider.createContext("/v1/responses", exchange -> {
            this.sent.set(JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        this.provider.start();
    }

    @AfterEach
    void stop() {
        this.provider.stop(0);
    }
}
