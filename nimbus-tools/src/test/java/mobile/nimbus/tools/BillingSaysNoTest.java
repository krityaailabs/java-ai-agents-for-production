package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatusCode;

/**
 * Section 17. Only billing's own refusals are a no. A 4xx can come from something on the way, or be about this server's
 * token: then billing said nothing, and an approved credit must not be closed as refused for good.
 */
class BillingSaysNoTest {

    @ParameterizedTest
    @ValueSource(ints = { 404, 409, 422 })
    void billingsOwnRefusalsAreANo(int status) {
        assertThat(Billing.saysNo(HttpStatusCode.valueOf(status))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 401, 403, 408, 429, 500, 502, 503, 504 })
    void everythingElseIsNoAnswer(int status) {
        assertThat(Billing.saysNo(HttpStatusCode.valueOf(status))).isFalse();
    }

}
