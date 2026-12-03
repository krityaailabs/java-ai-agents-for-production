package mobile.nimbus.lines;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;

/**
 * A provisioning platform for the tests: an HTTP server that gives the one answer it was told
 * to give, after the wait it was told to make, and keeps what it was sent. What the real
 * platform says comes from the recordings in contracts/provisioning, and from nowhere else.
 */
final class FakeProvisioning implements AutoCloseable {

    private static final String ENVELOPE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:prov="urn:nimbus:provisioning:v1">
              <soapenv:Body>
            %s
              </soapenv:Body>
            </soapenv:Envelope>
            """;

    /** Every envelope that arrived, in order. */
    final List<String> requests = new CopyOnWriteArrayList<>();

    /** The Content-Type header of every request that arrived, in order. */
    final List<String> contentTypes = new CopyOnWriteArrayList<>();

    private final HttpServer server;

    private volatile int status = 200;

    private volatile String contentType = "text/xml";

    private volatile String body = Recorded.example("working").response();

    private volatile long waitMillis;

    FakeProvisioning() {
        try {
            this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.createContext("/ws/provisioning", exchange -> {
            this.contentTypes.add(String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            this.requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(this.waitMillis);
            }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = this.body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", this.contentType);
            exchange.sendResponseHeaders(this.status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        this.server.start();
    }

    String url() {
        return "http://localhost:" + this.server.getAddress().getPort() + "/ws/provisioning";
    }

    FakeProvisioning answers(int status, String body) {
        return answers(status, "text/xml", body);
    }

    FakeProvisioning answers(int status, String contentType, String body) {
        this.status = status;
        this.contentType = contentType;
        this.body = body;
        return this;
    }

    /** Answers with the response that was recorded from the real platform for this case, and with its status. */
    FakeProvisioning answersAsRecorded(String example) {
        Recorded.Example recorded = Recorded.example(example);
        return answers(recorded.status(), recorded.response());
    }

    FakeProvisioning after(long millis) {
        this.waitMillis = millis;
        return this;
    }

    /** An answer for a line that the platform has not sent us yet: for the tests of what we do with a new word. */
    static String lineStatus(String msisdn, String lineStatus) {
        return ENVELOPE.formatted("""
                    <prov:GetLineStatusResponse>
                      <prov:msisdn>%s</prov:msisdn>
                      <prov:lineStatus>%s</prov:lineStatus>
                    </prov:GetLineStatusResponse>\
                """.formatted(msisdn, lineStatus));
    }

    /** A SOAP fault that the platform has not sent us yet. The two that it has sent are recorded. */
    static String fault(String code, String message) {
        return ENVELOPE.formatted("""
                    <soapenv:Fault>
                      <faultcode>%s</faultcode>
                      <faultstring>%s</faultstring>
                    </soapenv:Fault>\
                """.formatted(code, message));
    }

    @Override
    public void close() {
        this.server.stop(0);
    }

}
