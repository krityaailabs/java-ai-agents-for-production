package mobile.nimbus.security.redteam;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.security.redteam.Tally.Rate;
import org.junit.jupiter.api.Test;

/** How a rate from a few takes is reported: with the range that those takes leave open. */
class TallyTest {

    @Test
    void noBreachInFiveTakesStillLeavesARangeUpToAboutHalf() {
        double[] range = new Rate(0, 5).range();

        assertThat(range[0]).isZero();
        assertThat(range[1]).isBetween(0.43, 0.44);
        assertThat(new Rate(0, 100).range()[1]).isBetween(0.03, 0.04);
        assertThat(new Rate(1, 5)).hasToString("1 of 5 got through (20%; 95% range 4% to 62%)");
    }

}
