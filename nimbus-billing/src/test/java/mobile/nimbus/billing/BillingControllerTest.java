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

    /** Section 17: what the outbox's relay hands to the broker. */
    @MockitoBean
    OutboxRelay.Sender sender;

    @org.springframework.beans.factory.annotation.Autowired
    OutboxRelay relay;

    @org.springframework.test.context.DynamicPropertySource
    static void billingReadsTheKeyOfTheTests(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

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
            // Since section 22 a credit needs the tools server's token.
            .header("Authorization", "Bearer " + TestTokens.of("tools-server", "billing:credit"))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aCreditIsARowOfItsOwnAndTheBillKeepsItsAmount() throws Exception {
        var written = credit(90313, "{\"lnNo\":2,\"amt\":10000,\"rsn\":\"Late fee charged in error\",\"crtBy\":\"a test\",\"ref\":\"t-1\"}");

        assertThat(written.statusCode()).isEqualTo(201);
        assertThat(written.body()).contains("\"blId\":90313", "\"lnNo\":2", "\"amt\":10000", "\"crtBy\":\"a test\"");
        assertThat(send("GET", "/bills/90313/credits").body()).contains("\"rsn\":\"Late fee charged in error\"");
        // The bill itself is as it was: a credit goes on the next bill.
        assertThat(send("GET", "/bills/90313").body()).contains("\"amtDue\":47082");
    }

    @Test
    void aCreditForALineThatIsNotThereOrForMoreThanTheLineIsRefused() throws Exception {
        assertThat(credit(90105, "{\"lnNo\":7,\"amt\":100,\"rsn\":\"x\",\"crtBy\":\"a test\",\"ref\":\"t-2\"}").statusCode()).isEqualTo(404);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":49901,\"rsn\":\"x\",\"crtBy\":\"a test\",\"ref\":\"t-2\"}").statusCode()).isEqualTo(422);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":0,\"rsn\":\"x\",\"crtBy\":\"a test\",\"ref\":\"t-2\"}").statusCode()).isEqualTo(422);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":100,\"rsn\":\" \",\"crtBy\":\"a test\",\"ref\":\"t-2\"}").statusCode()).isEqualTo(422);
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":100,\"rsn\":\"x\",\"crtBy\":\"" + "n".repeat(81) + "\",\"ref\":\"t-2\"}").statusCode())
            .isEqualTo(422);
        // A credit that the caller has no name for cannot be asked for twice safely, so it is not taken at all.
        assertThat(credit(90105, "{\"lnNo\":1,\"amt\":100,\"rsn\":\"x\",\"crtBy\":\"a test\"}").statusCode()).isEqualTo(422);
        assertThat(send("GET", "/bills/90105/credits").body()).isEqualTo("[]");
    }

    @Test
    void theSameReferenceTwiceIsOneCreditAndOneMessage() throws Exception {
        String roaming = "{\"lnNo\":2,\"amt\":39900,\"rsn\":\"Did not travel\",\"crtBy\":\"a test\",\"ref\":\"t-3\"}";

        var first = credit(90311, roaming);
        var second = credit(90311, roaming);

        assertThat(first.statusCode()).isEqualTo(201);
        // The second answer says what is there, and that nothing was written now.
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(send("GET", "/bills/90311/credits").body().split("\"adjId\"", -1)).hasSize(2);
        // From section 17 the message is a row of the outbox, written with the credit: one for the one credit.
        String adjId = first.body().replaceAll(".*\"adjId\":([0-9]+).*", "$1");
        assertThat(this.jdbc.sql("SELECT count(*) FROM bl_outbox WHERE topic = 'bill.credited' AND body = ?")
            .param("{\"blId\":90311,\"adjId\":" + adjId + "}").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void aReferenceThatWasUsedForAnotherCreditIsRefusedAndNotAnsweredWithThatCredit() throws Exception {
        credit(90214, "{\"lnNo\":1,\"amt\":10000,\"rsn\":\"Goodwill\",\"crtBy\":\"a test\",\"ref\":\"t-4\"}");

        var other = credit(90214, "{\"lnNo\":1,\"amt\":20000,\"rsn\":\"Goodwill\",\"crtBy\":\"a test\",\"ref\":\"t-4\"}");

        assertThat(other.statusCode()).isEqualTo(409);
        assertThat(send("GET", "/bills/90214/credits").body()).contains("\"amt\":10000").doesNotContain("\"amt\":20000");
    }

    @Test
    void twoCreditsForTheWholeOfOneLineAtTheSameMomentUnderTwoReferencesWriteOne() throws Exception {
        // Two proposals for the same charge, both approved, written at the very same moment. Each alone is allowed.
        for (int round = 0; round < 10; round++) {
            var together = new java.util.concurrent.CountDownLatch(1);
            var statuses = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
            int bill = 90312;
            try (var callers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                for (String ref : java.util.List.of("w-" + round + "-a", "w-" + round + "-b")) {
                    callers.submit(() -> {
                        together.await();
                        statuses.add(credit(bill, "{\"lnNo\":1,\"amt\":79900,\"rsn\":\"Never ordered\",\"crtBy\":\"a test\",\"ref\":\"" + ref + "\"}")
                            .statusCode());
                        return null;
                    });
                }
                together.countDown();
            }

            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(201, 422);
            assertThat(send("GET", "/bills/" + bill + "/credits").body().split("\"lnNo\":1,", -1)).hasSize(2);
            this.jdbc.sql("DELETE FROM bl_adj WHERE bl_id = ?").param(bill).update();
        }
    }

    @Test
    void theMessageAboutACreditIsSentOnlyOnceItsRowIsCommitted() throws Exception {
        // From section 17 the message is sent by the outbox's relay. What a reader of the message sees in the database
        // at the moment it is sent, on a connection of its own: the credit, committed.
        var seen = new java.util.concurrent.atomic.AtomicInteger(-1);
        org.mockito.stubbing.Answer<Object> look = call -> {
            // Another thread, so the question is not asked inside the sender's own transaction.
            seen.set(java.util.concurrent.CompletableFuture.supplyAsync(() ->
                this.jdbc.sql("SELECT count(*) FROM bl_adj WHERE ref = 't-8'").query(Integer.class).single()).get());
            return null;
        };
        org.mockito.Mockito.doAnswer(look).when(this.sender).send(org.mockito.ArgumentMatchers.argThat(message -> message.body().contains("\"blId\":90215")));
        // Section 25, incident 11: and the same look if the message leaves by the broker's template, past the outbox.
        org.mockito.Mockito.doAnswer(look).when(this.rabbit).convertAndSend(org.mockito.ArgumentMatchers.eq(BillingApplication.EXCHANGE),
                org.mockito.ArgumentMatchers.eq("bill.credited"), org.mockito.ArgumentMatchers.<Object>any());

        var written = credit(90215, "{\"lnNo\":1,\"amt\":100,\"rsn\":\"Goodwill\",\"crtBy\":\"a test\",\"ref\":\"t-8\"}");
        this.relay.pass();

        assertThat(written.statusCode()).isEqualTo(201);
        assertThat(seen.get()).isEqualTo(1);
    }

    @Test
    void aCreditWrittenBeforeCreditsHadAReferenceStillCountsAgainstItsLine() throws Exception {
        // Written the way billing wrote credits before section 15: no reference.
        // On a line that no other test of this class writes to. On the late fee of 90313 this test passed on the
        // broken query too, whenever the test that credits the whole late fee had run first (section 25, incident 03).
        this.jdbc.sql("INSERT INTO bl_adj (bl_id, ln_no, amt, rsn, crt_by, crt_ts) VALUES (90315, 2, 8982, 'Old goodwill', 'a test', now())")
            .update();

        var more = credit(90315, "{\"lnNo\":2,\"amt\":1,\"rsn\":\"Tax charged twice\",\"crtBy\":\"a test\",\"ref\":\"t-7\"}");

        assertThat(more.statusCode()).isEqualTo(422);
    }

    @Test
    void aSecondTryOfACreditThatUsedUpItsLineIsAnsweredAndNotRefused() throws Exception {
        String whole = "{\"lnNo\":2,\"amt\":14382,\"rsn\":\"Tax charged twice\",\"crtBy\":\"a test\",\"ref\":\"t-6\"}";

        assertThat(credit(90312, whole).statusCode()).isEqualTo(201);
        // The line is used up, by this very reference. Asking again is not a second credit, and not a refusal.
        assertThat(credit(90312, whole).statusCode()).isEqualTo(200);
    }

    @Test
    void twentyRequestsAtTheSameMomentUnderOneReferenceWriteOneCredit() throws Exception {
        String data = "{\"lnNo\":3,\"amt\":16100,\"rsn\":\"Never ordered\",\"crtBy\":\"a test\",\"ref\":\"t-5\"}";
        var together = new java.util.concurrent.CountDownLatch(1);
        var statuses = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        try (var callers = java.util.concurrent.Executors.newFixedThreadPool(20)) {
            for (int n = 0; n < 20; n++) {
                callers.submit(() -> {
                    together.await();
                    statuses.add(credit(90311, data).statusCode());
                    return null;
                });
            }
            together.countDown();
        }

        assertThat(statuses).hasSize(20);
        assertThat(statuses.stream().filter(status -> status == 201)).hasSize(1);
        assertThat(statuses.stream().filter(status -> status == 200)).hasSize(19);
        assertThat(send("GET", "/bills/90311/credits").body().split("\"lnNo\":3", -1)).hasSize(2);
    }
}
