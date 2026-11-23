package mobile.nimbus.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Runs the whole ask flow with no key and no network. The model's side comes from the
 * recordings; billing's side comes from a stand-in that returns what the real service returned
 * on the day of recording.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = { "nimbus.replay.port=18099" })
class AskReplayTest {

    @MockitoBean
    BillingClient billing;

    @Value("${local.server.port}")
    int port;

    @BeforeEach
    void billingAnswersAsRecorded() {
        given(this.billing.latestBill(1042)).willReturn(Optional
            .of(new BillingClient.LatestBill(90311, "2026-10", "1249.62", "INR", "2026-11-05", "UNPAID")));
    }

    private HttpResponse<String> ask(String json) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/ask"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void answersARecordedQuestionFromTheRecording() throws Exception {
        var response = ask("""
                {"customerId": 1042, "question": "What is the latest bill and is it paid?"}""");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("1,249.62").contains("unpaid");
    }

    @Test
    void reportsTheTokensOfBothModelCalls() throws Exception {
        var response = ask("""
                {"customerId": 1042, "question": "What is the latest bill and is it paid?"}""");

        // Recording 1 used 121 + 20 tokens, recording 2 used 195 + 35.
        assertThat(response.body()).containsPattern("\"promptTokens\"\s*:\s*316").containsPattern("\"completionTokens\"\s*:\s*55");
    }

    @Test
    void aQuestionThatWasNeverRecordedIsAMissNotAGuess() throws Exception {
        var response = ask("""
                {"customerId": 1042, "question": "What is the latest bill and is it paid"}""");

        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(response.body()).contains("Replay miss").contains("s00-01-").contains("$.input[0].content");
    }
}
