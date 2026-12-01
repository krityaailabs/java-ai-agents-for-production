package mobile.nimbus.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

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

/**
 * Lab s17, part 4. Copy this file to nimbus-billing/src/test/java/mobile/nimbus/billing/ and make it pass.
 *
 * Since lecture 17.7 the message about a credit is a row of billing's outbox, written in the same
 * transaction as the credit. The payment of a bill still sends its message straight to the broker,
 * after an update that is not in a transaction at all. Make the payment do what the credit does.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "nimbus.billing.outbox.every=1h")
class LabPaymentOutboxTest {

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

    int pay(int bill) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/bills/" + bill + "/payments"))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    int messages(String body) {
        return this.jdbc.sql("SELECT count(*) FROM bl_outbox WHERE topic = 'bill.paid' AND body = ?").param(body).query(Integer.class).single();
    }

    @Test
    void aPaymentLeavesItsMessageInTheOutboxAndDoesNotTalkToTheBroker() throws Exception {
        assertThat(pay(90314)).isEqualTo(202);

        assertThat(messages("{\"blId\":90314}")).isEqualTo(1);
        verify(this.rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    void aSecondPaymentOfTheSameBillLeavesNoSecondMessage() throws Exception {
        pay(90313);

        assertThat(pay(90313)).isEqualTo(409);
        assertThat(messages("{\"blId\":90313}")).isEqualTo(1);
    }

}
