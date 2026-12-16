package mobile.nimbus.assistant.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The route of the model on our own machine: its own address behind it, and what happens when nothing listens there. */
class LocalRouteTest {

    @TempDir
    Path recordings;

    static int freePort() throws IOException {
        try (var socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    ReplayServer recording(int port, String localUpstream) throws IOException {
        return new ReplayServer(new ReplayProperties("record", port, "http://localhost:1/provider", this.recordings.toString(), "test", 0,
                false, 0, 0, null, false, localUpstream));
    }

    static HttpResponse<String> ask(int port) throws IOException, InterruptedException {
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/local/api/chat"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"model\":\"a-question-of-LocalRouteTest\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    long saved() throws IOException {
        try (var files = Files.list(this.recordings)) {
            return files.count();
        }
    }

    @Test
    void aLocalCallGoesToTheLocalModelWithoutThePrefix() throws Exception {
        var asked = new AtomicReference<String>();
        HttpServer model = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        model.createContext("/", exchange -> {
            asked.set(exchange.getRequestURI().getPath());
            byte[] body = "{\"message\":\"hello\"}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        model.start();
        int port = freePort();
        ReplayServer server = recording(port, "http://localhost:" + model.getAddress().getPort());
        try {
            assertThat(ask(port).body()).contains("hello");
            assertThat(asked.get()).isEqualTo("/api/chat");
            assertThat(saved()).isEqualTo(1);
        }
        finally {
            server.destroy();
            model.stop(0);
        }
    }

    @Test
    void whenTheLocalModelIsDownTheCallFailsAndNothingIsRecorded() throws Exception {
        int port = freePort();
        ReplayServer server = recording(port, "http://localhost:" + freePort());
        try {
            assertThatThrownBy(() -> ask(port)).isInstanceOf(IOException.class);
            assertThat(saved()).isZero();
        }
        finally {
            server.destroy();
        }
    }
}
