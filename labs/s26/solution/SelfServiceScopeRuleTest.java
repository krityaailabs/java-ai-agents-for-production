package mobile.nimbus.assistant.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * The lab of section 26, one solution: record 0011 held by a rule on the shipped properties.
 * Copy it to nimbus-assistant/src/test/java/mobile/nimbus/assistant/board/.
 */
class SelfServiceScopeRuleTest {

    /** Record 0011: the customer's host does not ask for the detail scope, and its client cannot get it. */
    @Test
    void theSelfServiceHostCannotAskForBillDetail() throws IOException {
        Properties assistant = BoardRulesTest.properties("nimbus-assistant");
        assertThat(BoardRulesTest.listed(assistant.getProperty("nimbus.loop.scope"))).as("nimbus.loop.scope (record 0011)")
            .doesNotContain("bills:detail");

        Properties auth = BoardRulesTest.properties("nimbus-auth");
        assertThat(BoardRulesTest.listed(auth.getProperty("spring.security.oauth2.authorizationserver.client.selfservice.registration.scopes")))
            .as("the scopes the self-service client may ask for (record 0011)")
            .doesNotContain("bills:detail");
    }

}
