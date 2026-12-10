package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Section 22: this server writes to billing with a token of its own, asked for in its own name and
 * for billing only. Reading needs none, so a read carries none. Billing and the authorization
 * server are stand-ins here that write down what they were sent.
 */
@SpringBootTest(webEnvironment = WebEnvironment.NONE)
class BillingTokenTest {

    /** What arrived, one line per request: the method, the path, and the Authorization header or "none". */
    static final List<String> billingSaw = new CopyOnWriteArrayList<>();

    /** The forms that the token endpoint was sent. */
    static final List<String> tokenRequests = new CopyOnWriteArrayList<>();

    /** How many of the next credits billing refuses with 401, as it does for a token signed with keys it no longer has. */
    static final java.util.concurrent.atomic.AtomicInteger refuseNext = new java.util.concurrent.atomic.AtomicInteger();

    static final HttpServer BILLING = server(exchange -> {
        if (exchange.getRequestMethod().equals("POST") && refuseNext.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            billingSaw.add("POST refused " + exchange.getRequestHeaders().getFirst("Authorization"));
            answer(exchange, 401, "");
            return;
        }
        billingSaw.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                + (exchange.getRequestHeaders().getFirst("Authorization") == null ? "none" : exchange.getRequestHeaders().getFirst("Authorization")));
        String body = exchange.getRequestMethod().equals("GET")
                ? "{\"hdr\":{\"blId\":90311,\"custId\":1042,\"blPrd\":\"202610\",\"amtDue\":124962,\"dueDt\":\"2026-11-05\",\"stat\":\"U\"},"
                        + "\"lns\":[{\"lnNo\":2,\"chrgCd\":\"ROAM\",\"dscr\":\"International roaming pack, 7 days\",\"amt\":39900}]}"
                : exchange.getRequestURI().getPath().endsWith("/reversal") ? "{\"lnNo\":2,\"amt\":-39900,\"ref\":\"ref-1/reversal\"}" : "";
        answer(exchange, exchange.getRequestMethod().equals("GET") ? 200 : 201, body);
    });

    static final HttpServer AUTH = server(exchange -> {
        tokenRequests.add(exchange.getRequestHeaders().getFirst("Authorization") + " "
                + URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        answer(exchange, 200, "{\"access_token\":\"token-for-billing\",\"token_type\":\"Bearer\",\"expires_in\":300}");
    });

    @DynamicPropertySource
    static void standIns(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
        registry.add("nimbus.billing.base-url", () -> "http://localhost:" + BILLING.getAddress().getPort());
        registry.add("spring.security.oauth2.client.provider.nimbus.token-uri",
                () -> "http://localhost:" + AUTH.getAddress().getPort() + "/oauth2/token");
    }

    @AfterAll
    static void stop() {
        BILLING.stop(0);
        AUTH.stop(0);
    }

    @Autowired
    Billing billing;

    @Autowired
    org.springframework.security.oauth2.client.OAuth2AuthorizedClientService tokens;

    /** Every test starts with no token kept, and with nothing seen. */
    @BeforeEach
    void nothingYet() {
        this.tokens.removeAuthorizedClient(BillingAccess.REGISTRATION, "tools-server");
        billingSaw.clear();
        tokenRequests.clear();
        refuseNext.set(0);
    }

    @Test
    void aCreditCarriesTheServersOwnTokenAndAReadCarriesNone() {
        this.billing.charges(90311);
        this.billing.credit(90311, 2, new BigDecimal("399.00"), "Did not travel.", "credit-desk for asha.k", "ref-1");

        assertThat(billingSaw).containsExactly("GET /bills/90311 none", "POST /bills/90311/credits Bearer token-for-billing");
    }

    @Test
    void takingACreditBackCarriesTheTokenAsWell() {
        this.billing.reverse(90311, "ref-1", "Approved by mistake.", "credit-desk for asha.k", "ref-1/reversal");

        assertThat(billingSaw).containsExactly("POST /bills/90311/credits/ref-1/reversal Bearer token-for-billing");
    }

    @Test
    void theTokenIsAskedForInThisServersNameForBillingAndForTheOneScope() {
        this.billing.credit(90311, 2, new BigDecimal("399.00"), "Did not travel.", "credit-desk for asha.k", "ref-2");

        // Basic tools-server:tools-local, in Base64.
        assertThat(tokenRequests).hasSize(1).allSatisfy(form -> assertThat(form)
            .startsWith("Basic dG9vbHMtc2VydmVyOnRvb2xzLWxvY2Fs ")
            .contains("grant_type=client_credentials", "scope=billing:credit", "resource=http://localhost:8082"));
    }

    @Test
    void theTokenIsKeptAndNotAskedForAgainForEveryCredit() {
        this.billing.credit(90311, 2, new BigDecimal("1.00"), "One.", "credit-desk for asha.k", "ref-3");
        int asked = tokenRequests.size();
        this.billing.credit(90311, 2, new BigDecimal("1.00"), "Two.", "credit-desk for asha.k", "ref-4");

        assertThat(tokenRequests).hasSize(asked);
    }

    @Test
    void aTokenThatBillingRefusesIsForgottenAndTheCreditIsNoAnswerNotANo() {
        refuseNext.set(1);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.billing.credit(90311, 2, new BigDecimal("1.00"), "One.",
                "credit-desk for asha.k", "ref-5"))
            .isNotInstanceOf(Billing.NotTaken.class);
        this.billing.credit(90311, 2, new BigDecimal("1.00"), "One.", "credit-desk for asha.k", "ref-5");

        // The refused token was dropped, and a new one was asked for before the second try.
        assertThat(tokenRequests).hasSize(2);
        assertThat(billingSaw).containsExactly("POST refused Bearer token-for-billing", "POST /bills/90311/credits Bearer token-for-billing");
    }

    private static HttpServer server(Handler handler) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    handler.handle(exchange);
                }
                finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        }
        catch (IOException failed) {
            throw new IllegalStateException(failed);
        }
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    interface Handler {

        void handle(HttpExchange exchange) throws IOException;

    }

}
