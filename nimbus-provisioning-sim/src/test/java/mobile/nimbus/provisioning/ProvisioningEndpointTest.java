package mobile.nimbus.provisioning;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.provisioning.min-delay-ms=0", "nimbus.provisioning.max-delay-ms=0",
                "nimbus.provisioning.fault-every=3" })
class ProvisioningEndpointTest {

    private static final String REQUEST = """
            <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:prov="urn:nimbus:provisioning:v1">
              <soapenv:Body>
                <prov:GetLineStatusRequest><prov:msisdn>+915550101042</prov:msisdn></prov:GetLineStatusRequest>
              </soapenv:Body>
            </soapenv:Envelope>
            """;

    @Value("${local.server.port}")
    int port;

    private HttpResponse<String> call() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/ws/provisioning"))
            .header("Content-Type", "text/xml")
            .POST(HttpRequest.BodyPublishers.ofString(REQUEST))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void answersTwiceThenFaultsOnTheThirdCall() throws Exception {
        var first = call();
        var second = call();
        var third = call();

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.body()).contains("<prov:lineStatus>ACTIVE</prov:lineStatus>");
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(third.statusCode()).isEqualTo(500);
        assertThat(third.body()).contains("<faultstring>PRV-503 Network element busy</faultstring>");
    }
}
