package mobile.nimbus.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BillingControllerTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))
        .withCopyFileToContainer(MountableFile.forHostPath("../db/init"), "/docker-entrypoint-initdb.d");

    @MockitoBean
    RabbitTemplate rabbit;

    @Value("${local.server.port}")
    int port;

    private HttpResponse<String> send(String method, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void listsBillsNewestFirstInMinorUnits() throws Exception {
        var response = send("GET", "/customers/1042/bills");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith(
                "[{\"blId\":90311,\"custId\":1042,\"blPrd\":\"202610\",\"amtDue\":124962,\"dueDt\":\"2026-11-05\",\"stat\":\"U\"}");
    }

    @Test
    void billDetailCarriesItsLines() throws Exception {
        var response = send("GET", "/bills/90311");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"chrgCd\":\"ROAM\"").contains("\"amt\":39900");
    }

    @Test
    void payingABillPublishesOnceAndRefusesTheSecondAttempt() throws Exception {
        assertThat(send("POST", "/bills/90314/payments").statusCode()).isEqualTo(202);
        assertThat(send("POST", "/bills/90314/payments").statusCode()).isEqualTo(409);

        verify(this.rabbit).convertAndSend(BillingApplication.EXCHANGE, "bill.paid", "{\"blId\":90314}");
    }

    private HttpResponse<String> credit(int bill, String json) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/bills/" + bill + "/credits"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aCreditIsARowOfItsOwnAndTheBillKeepsItsAmount() throws Exception {
        var written = credit(90313, "{\"lnNo\":2,\"amt\":10000,\"rsn\":\"Late fee charged in error\",\"crtBy\":\"a test\"}");

        assertThat(written.statusCode()).isEqualTo(201);
        assertThat(written.body()).contains("\"blId\":90313", "\"lnNo\":2", "\"amt\":10000", "\"crtBy\":\"a test\"");
        assertThat(send("GET", "/bills/90313/credits").body()).contains("\"rsn\":\"Late fee charged in error\"");
        // The bill itself is as it was: a credit goes on the next bill.
        assertThat(send("GET", "/bills/90313").body()).contains("\"amtDue\":47082");
    }

    @Test
    void aCreditForALineThatIsNotThereOrForMoreThanTheLineIsRefused() throws Exception {
        assertThat(credit(90105, "{\"lnNo\":7,\"amt\":100,\"rsn\":\"x\",\"crtBy\":\"a test\"}").statusCode()).isEqualTo(404);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":49901,\"rsn\":\"x\",\"crtBy\":\"a test\"}").statusCode()).isEqualTo(422);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":0,\"rsn\":\"x\",\"crtBy\":\"a test\"}").statusCode()).isEqualTo(422);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":100,\"rsn\":\" \",\"crtBy\":\"a test\"}").statusCode()).isEqualTo(422);
        assertThat(send("GET", "/bills/90105/credits").body()).isEqualTo("[]");
    }
}
