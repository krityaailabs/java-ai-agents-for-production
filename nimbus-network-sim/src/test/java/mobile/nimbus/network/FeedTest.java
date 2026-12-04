package mobile.nimbus.network;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FeedTest {

    @Test
    void theSameEventIsTheSameTextInEveryRun() {
        String once = FeedController.event("a", "T-4117", "+914117000007", 7, "DOWN", 1);

        assertThat(once).isEqualTo(FeedController.event("a", "T-4117", "+914117000007", 7, "DOWN", 1));
        assertThat(once).isEqualTo("{\"eventId\":\"a-T-4117-000007-DOWN\",\"line\":\"+914117000007\",\"tower\":\"T-4117\","
                + "\"status\":\"DOWN\",\"seq\":1,\"at\":\"2026-11-12T09:14:00.007Z\"}");
    }

    @Test
    void aLineComesBackAMinuteAfterItWentDownWithTheNextNumber() {
        assertThat(FeedController.event("a", "T-4117", "+914117000007", 7, "UP", 2)).contains("\"seq\":2")
            .contains("\"at\":\"2026-11-12T09:15:00.007Z\"")
            .contains("a-T-4117-000007-UP");
    }

    @Test
    void theNumbersOfALineGoOnFromOneOutageToTheNext() {
        var feed = new FeedController(null);

        assertThat(feed.next("+914117000007")).isEqualTo(1);
        assertThat(feed.next("+914117000007")).isEqualTo(2);
        assertThat(feed.next("+914117000008")).isEqualTo(1);
        // A feed that is started again begins at one again.
        assertThat(new FeedController(null).next("+914117000007")).isEqualTo(1);
    }

    @Test
    void twoTowersNeverShareALine() {
        assertThat(FeedController.line("T-4117", 7)).isEqualTo("+914117000007");
        assertThat(FeedController.line("T-2051", 7)).isEqualTo("+912051000007");
    }

    @Test
    void aTowerWithPlannedWorkSaysSo() {
        var tower = new TowerController().tower("T-2051").getBody();

        assertThat(tower.plannedWork().reason()).isEqualTo("antenna replacement");
        assertThat(new TowerController().tower("T-9999").getStatusCode().value()).isEqualTo(404);
    }
}
