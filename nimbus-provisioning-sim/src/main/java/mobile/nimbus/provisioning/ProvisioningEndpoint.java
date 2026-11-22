package mobile.nimbus.provisioning;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stands in for the provisioning platform. One operation, GetLineStatus. It is slow, and now
 * and then it fails, because the system it imitates is slow and now and then fails.
 */
@RestController
public class ProvisioningEndpoint {

    private static final Pattern MSISDN = Pattern.compile("<(?:\\w+:)?msisdn>\\s*([^<\\s]+)\\s*</(?:\\w+:)?msisdn>");

    private static final String ENVELOPE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:prov="urn:nimbus:provisioning:v1">
              <soapenv:Body>
            %s
              </soapenv:Body>
            </soapenv:Envelope>
            """;

    private final long minDelayMs;

    private final long maxDelayMs;

    private final int faultEvery;

    private final AtomicLong calls = new AtomicLong();

    public ProvisioningEndpoint(@Value("${nimbus.provisioning.min-delay-ms}") long minDelayMs,
            @Value("${nimbus.provisioning.max-delay-ms}") long maxDelayMs,
            @Value("${nimbus.provisioning.fault-every}") int faultEvery) {
        this.minDelayMs = minDelayMs;
        this.maxDelayMs = maxDelayMs;
        this.faultEvery = faultEvery;
    }

    @PostMapping(path = "/ws/provisioning", consumes = MediaType.TEXT_XML_VALUE, produces = MediaType.TEXT_XML_VALUE)
    public ResponseEntity<String> getLineStatus(@RequestBody String envelope) throws InterruptedException {
        long call = this.calls.incrementAndGet();
        if (this.maxDelayMs > 0) {
            Thread.sleep(ThreadLocalRandom.current().nextLong(this.minDelayMs, this.maxDelayMs + 1));
        }
        if (this.faultEvery > 0 && call % this.faultEvery == 0) {
            return ResponseEntity.status(500).body(fault("soapenv:Server", "PRV-503 Network element busy"));
        }
        Matcher matcher = MSISDN.matcher(envelope);
        if (!matcher.find()) {
            return ResponseEntity.status(500).body(fault("soapenv:Client", "PRV-400 msisdn is required"));
        }
        String msisdn = matcher.group(1);
        String status = msisdn.endsWith("105") ? "BARRED" : "ACTIVE";
        return ResponseEntity.ok(ENVELOPE.formatted("""
                    <prov:GetLineStatusResponse>
                      <prov:msisdn>%s</prov:msisdn>
                      <prov:lineStatus>%s</prov:lineStatus>
                    </prov:GetLineStatusResponse>\
                """.formatted(msisdn, status)));
    }

    private static String fault(String code, String message) {
        return ENVELOPE.formatted("""
                    <soapenv:Fault>
                      <faultcode>%s</faultcode>
                      <faultstring>%s</faultstring>
                    </soapenv:Fault>\
                """.formatted(code, message));
    }
}
