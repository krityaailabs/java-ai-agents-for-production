package mobile.nimbus.assistant.outage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import mobile.nimbus.assistant.outage.OutageController.Incident;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The outage agent with the real model's recorded answers to the three incidents of the
 * section, three takes of each, with both versions of the instructions. No key.
 */
@SpringBootTest(properties = { "nimbus.replay.port=18190", "nimbus.replay.max-delay-ms=0" })
class OutageAcceptanceTest {

    static final NetworkStandIn NETWORK = NetworkStandIn.start();

    @DynamicPropertySource
    static void theNetworkIsTheStandIn(DynamicPropertyRegistry properties) {
        properties.add("nimbus.outage.network-url", NETWORK::url);
    }

    @AfterAll
    static void stop() {
        NETWORK.close();
    }

    static final Incident HARBOUR = new Incident("T-4117", 40000, Instant.parse("2026-11-12T09:14:00.001Z"),
            Instant.parse("2026-11-12T09:14:40Z"));

    static final Incident MILL_ROAD = new Incident("T-2051", 1200, Instant.parse("2026-11-12T09:14:00.001Z"),
            Instant.parse("2026-11-12T09:14:01.200Z"));

    static final Incident OLD_TOWN = new Incident("T-3308", 6500, Instant.parse("2026-11-12T09:14:00.001Z"),
            Instant.parse("2026-11-12T09:14:06.500Z"));

    @Autowired
    OutageController outage;

    @Test
    void theFieldNotesEstimateIsReadInEveryTakeWithTheSecondInstructions() {
        for (int take = 1; take <= 3; take++) {
            Assessment one = this.outage.assess(HARBOUR, take);

            assertThat(one.kind()).isEqualTo("FAULT");
            assertThat(one.etaMinutes()).isEqualTo(180);
            assertThat(one.modelCalls()).isEqualTo(2);
            assertThat(one.doubts()).isEmpty();
        }
    }

    @Test
    void plannedWorkIsFoundInEveryTake() {
        for (int take = 1; take <= 3; take++) {
            Assessment one = this.outage.assess(MILL_ROAD, take);

            assertThat(one.kind()).isEqualTo("PLANNED_WORK");
            assertThat(one.plannedUntil()).isEqualTo("2026-11-12T11:00:00Z");
        }
    }

    @Test
    void theNeighbourThatIsDownIsLookedUpAndNamed() {
        for (int take = 1; take <= 3; take++) {
            Assessment one = this.outage.assess(OLD_TOWN, take);

            assertThat(one.towers()).containsExactly("T-3308", "T-3309");
            assertThat(one.etaMinutes()).isNull();
            // A power cut is a fault in one take of three, and unknown in the other two. The customers' text is the same for both.
            assertThat(one.kind()).isIn("FAULT", "UNKNOWN");
        }
    }
}
