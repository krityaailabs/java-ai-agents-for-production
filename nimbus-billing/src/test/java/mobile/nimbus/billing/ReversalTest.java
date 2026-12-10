package mobile.nimbus.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Section 17: a credit is taken back by a row of its own, once, and never deleted. Against PostgreSQL. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "nimbus.billing.outbox.every=1h")
class ReversalTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))
        .withCopyFileToContainer(MountableFile.forHostPath("../db/init"), "/docker-entrypoint-initdb.d");

    @MockitoBean
    RabbitTemplate rabbit;

    @Autowired
    JdbcClient jdbc;

    @Value("${local.server.port}")
    int port;

    /** Section 22: a write to billing needs the tools server's token. These tests send one. */
    @org.springframework.test.context.DynamicPropertySource
    static void billingReadsTheKeyOfTheTests(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    HttpResponse<String> post(String path, String json) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + TestTokens.of("tools-server", "billing:credit"))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> credit(int bill, int line, int amt, String ref) throws Exception {
        return post("/bills/" + bill + "/credits", "{\"lnNo\":" + line + ",\"amt\":" + amt
                + ",\"rsn\":\"Did not travel\",\"crtBy\":\"a test\",\"ref\":\"" + ref + "\"}");
    }

    HttpResponse<String> reverse(int bill, String creditRef, String ref) throws Exception {
        return post("/bills/" + bill + "/credits/" + creditRef + "/reversal",
                "{\"rsn\":\"Given twice\",\"crtBy\":\"a test\",\"ref\":\"" + ref + "\"}");
    }

    @Test
    void aCreditIsTakenBackByARowOfTheOppositeAmountAndBothStay() throws Exception {
        String credit = credit(90311, 2, 19950, "r-1").body();
        String adjId = credit.replaceAll(".*\"adjId\":([0-9]+).*", "$1");

        var back = reverse(90311, "r-1", "r-1/reversal");

        assertThat(back.statusCode()).isEqualTo(201);
        assertThat(back.body()).contains("\"lnNo\":2", "\"amt\":-19950", "\"ref\":\"r-1/reversal\"");
        assertThat(this.jdbc.sql("SELECT count(*) FROM bl_adj WHERE ref IN ('r-1', 'r-1/reversal')").query(Integer.class).single()).isEqualTo(2);
        assertThat(this.jdbc.sql("SELECT rev_of FROM bl_adj WHERE ref = 'r-1/reversal'").query(Integer.class).single()).isEqualTo(Integer.parseInt(adjId));
        assertThat(this.jdbc.sql("SELECT count(*) FROM bl_outbox WHERE topic = 'bill.credit-reversed' AND body LIKE ?")
            .param("%\"reverses\":" + adjId + "}").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void theSameReversalAskedForAgainIsAnsweredWithTheOneThereIs() throws Exception {
        credit(90214, 1, 100, "r-2");
        var first = reverse(90214, "r-2", "r-2/reversal");

        var again = reverse(90214, "r-2", "r-2/reversal");

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.body()).isEqualTo(first.body());
        assertThat(this.jdbc.sql("SELECT count(*) FROM bl_adj WHERE ref = 'r-2/reversal'").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void aCreditIsTakenBackOnceWhateverTheNameOfTheSecondTry() throws Exception {
        credit(90215, 1, 100, "r-3");
        reverse(90215, "r-3", "r-3/reversal");

        assertThat(reverse(90215, "r-3", "another name").statusCode()).isEqualTo(409);
        assertThat(reverse(90215, "r-3/reversal", "r-3/reversal/reversal").statusCode()).isEqualTo(404);
        assertThat(reverse(90215, "no-such-credit", "x").statusCode()).isEqualTo(404);
    }

    @Test
    void whatWasTakenBackCanBeCreditedAgain() throws Exception {
        assertThat(credit(90313, 2, 10000, "r-4").statusCode()).isEqualTo(201);
        assertThat(credit(90313, 2, 1, "r-5").statusCode()).isEqualTo(422);

        reverse(90313, "r-4", "r-4/reversal");

        assertThat(credit(90313, 2, 10000, "r-6").statusCode()).isEqualTo(201);
    }

}
