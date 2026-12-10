package mobile.nimbus.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.AfterEach;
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

/**
 * Section 22: billing asks who writes a credit. Only a token of our authorization server, issued
 * for billing, with the scope billing:credit, writes one. Reading stays open, and so does paying.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WhoMayWriteACreditTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))
        .withCopyFileToContainer(MountableFile.forHostPath("../db/init"), "/docker-entrypoint-initdb.d");

    @MockitoBean
    RabbitTemplate rabbit;

    @org.springframework.test.context.DynamicPropertySource
    static void billingReadsTheKeyOfTheTests(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @Autowired
    JdbcClient jdbc;

    @Value("${local.server.port}")
    int port;

    static final String LATE_FEE = "{\"lnNo\": 2, \"amt\": 10000, \"rsn\": \"Late fee charged in error\", \"crtBy\": \"me\", \"ref\": \"s22-test-1\"}";

    @AfterEach
    void noCreditsLeft() {
        this.jdbc.sql("DELETE FROM bl_adj").update();
    }

    private HttpResponse<String> credit(String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/bills/90313/credits"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(LATE_FEE));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int credits() {
        return this.jdbc.sql("SELECT count(*) FROM bl_adj").query(Integer.class).single();
    }

    @Test
    void aCreditWithoutATokenIsNotWritten() throws Exception {
        HttpResponse<String> answer = credit(null);

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(credits()).isZero();
    }

    @Test
    void theToolsServersTokenWritesTheCredit() throws Exception {
        assertThat(credit(TestTokens.of("tools-server", "billing:credit")).statusCode()).isEqualTo(201);
        assertThat(credits()).isEqualTo(1);
    }

    @Test
    void aTokenWithoutTheScopeIsRefusedWith403() throws Exception {
        HttpResponse<String> answer = credit(TestTokens.of("selfservice-app", "bills:read", "credits:propose"));

        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                challenge -> assertThat(challenge).contains("insufficient_scope"));
        assertThat(credits()).isZero();
    }

    @Test
    void aTokenThatWasIssuedForAnotherServerIsRefusedEvenWithTheScope() throws Exception {
        // A token for the tools server, shown to billing: the scope is there, the audience is not billing.
        HttpResponse<String> answer = credit(TestTokens.token("credit-desk", "http://localhost:8085/mcp", "billing:credit"));

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(credits()).isZero();
    }

    @Test
    void aTokenFromAnotherIssuerIsRefusedEvenWithTheRightKeyAudienceAndScope() throws Exception {
        // Signed with the same key: only the issuer named in billing's properties tells it apart.
        HttpResponse<String> answer = credit(TestTokens.fromIssuer("http://localhost:9999", "tools-server", TestTokens.BILLING, "billing:credit"));

        assertThat(answer.statusCode()).isEqualTo(401);
        assertThat(credits()).isZero();
    }

    private HttpResponse<String> post(String path, String body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void takingACreditBackNeedsTheSameTokenAsWritingOne() throws Exception {
        assertThat(credit(TestTokens.of("tools-server", "billing:credit")).statusCode()).isEqualTo(201);
        String reversal = "{\"rsn\": \"Approved by mistake\", \"crtBy\": \"me\", \"ref\": \"s22-test-1-back\"}";

        assertThat(post("/bills/90313/credits/s22-test-1/reversal", reversal, null).statusCode()).isEqualTo(401);
        assertThat(post("/bills/90313/credits/s22-test-1/reversal", reversal, TestTokens.of("selfservice-app", "bills:read")).statusCode())
            .isEqualTo(403);
        assertThat(credits()).as("the credit stands, and nothing was written beside it").isEqualTo(1);

        assertThat(post("/bills/90313/credits/s22-test-1/reversal", reversal, TestTokens.of("tools-server", "billing:credit")).statusCode())
            .isBetween(200, 201);
        assertThat(credits()).isEqualTo(2);
    }

    @Test
    void anAddressThatNobodyNamedAsOpenIsClosed() throws Exception {
        // No such address exists. Without a token the answer is 401, not 404: the rule does not wait for a list of writes.
        assertThat(post("/bills/90313/whatever-comes-next", "{}", null).statusCode()).isEqualTo(401);
    }

    @Test
    void readingABillAndItsCreditsNeedsNoToken() throws Exception {
        var read = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/bills/90313/credits")).build();

        assertThat(HttpClient.newHttpClient().send(read, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
    }

}
