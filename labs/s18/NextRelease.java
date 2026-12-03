import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The next release of the provisioning platform, as its owners might ship it without telling
 * anybody: a new word for a barred line, an element that was not there before, a fault for a
 * number that it does not know, and a new fault when it is busy. It answers in a quarter of a
 * second. It is for section 18, where a contract with a system that we do not own is tried.
 *
 * usage: java labs/s18/NextRelease.java          (listens on 8184)
 * Then: ./mvnw -q -pl nimbus-tools test -Dtest=ProvisioningProbe -Dnimbus.provisioning.probe=http://localhost:8184/ws/provisioning
 */
public class NextRelease {

    static final Pattern MSISDN = Pattern.compile("<(?:\\w+:)?msisdn>\\s*([^<\\s]+)\\s*</(?:\\w+:)?msisdn>");

    static final Set<String> SUBSCRIBERS = Set.of("+915550101042", "+915550101077", "+915550101105", "+915550101163",
            "+915550101210", "+915550101288");

    static final String ENVELOPE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:prov="urn:nimbus:provisioning:v1">
              <soapenv:Body>
            %s
              </soapenv:Body>
            </soapenv:Envelope>
            """;

    public static void main(String[] args) throws Exception {
        AtomicLong calls = new AtomicLong();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 8184), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/ws/provisioning", exchange -> {
            String envelope = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            long call = calls.incrementAndGet();
            int status = 200;
            String body;
            Matcher number = MSISDN.matcher(envelope);
            if (call % 4 == 0) {
                status = 500;
                body = fault("soapenv:Server", "PRV-429 Too many requests, retry later");
            }
            else if (!number.find()) {
                status = 500;
                body = fault("soapenv:Client", "PRV-400 msisdn is required");
            }
            else if (!SUBSCRIBERS.contains(number.group(1))) {
                status = 500;
                body = fault("soapenv:Client", "PRV-404 Unknown subscriber");
            }
            else if (number.group(1).endsWith("105")) {
                body = ENVELOPE.formatted("""
                            <prov:GetLineStatusResponse>
                              <prov:msisdn>%s</prov:msisdn>
                              <prov:lineStatus>SUSPENDED</prov:lineStatus>
                              <prov:reasonCode>NP</prov:reasonCode>
                            </prov:GetLineStatusResponse>\
                        """.formatted(number.group(1)));
            }
            else {
                body = ENVELOPE.formatted("""
                            <prov:GetLineStatusResponse>
                              <prov:msisdn>%s</prov:msisdn>
                              <prov:lineStatus>ACTIVE</prov:lineStatus>
                            </prov:GetLineStatusResponse>\
                        """.formatted(number.group(1)));
            }
            try {
                Thread.sleep(250);
            }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            System.out.println("NEXT RELEASE call " + call + " -> HTTP " + status);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/xml");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        System.out.println("The next release of provisioning on http://localhost:8184/ws/provisioning");
    }

    static String fault(String code, String message) {
        return ENVELOPE.formatted("""
                    <soapenv:Fault>
                      <faultcode>%s</faultcode>
                      <faultstring>%s</faultstring>
                    </soapenv:Fault>\
                """.formatted(code, message));
    }

}
