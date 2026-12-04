package mobile.nimbus.assistant.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The first instructions, as they were recorded: the estimate "three hours" was read in one take of three. */
@SpringBootTest(properties = { "nimbus.replay.port=18191", "nimbus.replay.max-delay-ms=0", "nimbus.outage.instructions=v1" })
class FirstInstructionsTest {

    static final NetworkStandIn NETWORK = NetworkStandIn.start();

    @DynamicPropertySource
    static void theNetworkIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.outage.network-url", NETWORK::url);
    }

    @AfterAll
    static void stop() {
        NETWORK.close();
    }

    @Autowired
    OutageController outage;

    @Test
    void theEstimateWasLeftOutInTwoTakesOfThree() {
        var estimates = new ArrayList<Integer>();
        for (int take = 1; take <= 3; take++) {
            estimates.add(this.outage.assess(OutageAcceptanceTest.HARBOUR, take).etaMinutes());
        }

        assertThat(estimates).containsExactly(null, 180, null);
    }
}
