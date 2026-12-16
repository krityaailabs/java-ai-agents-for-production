package mobile.nimbus.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LaptopPasswordTest {

    @Test
    void theLaptopPasswordOnADatabaseThatIsNotOnThisMachineIsWarnedAbout() {
        assertThat(LaptopPassword.warning("jdbc:postgresql://db.example.com:5432/nimbus", "tools-local")).isPresent();
    }

    @Test
    void theLaptopPasswordOnThisMachineOrAnotherPasswordIsNotWarnedAbout() {
        assertThat(LaptopPassword.warning("jdbc:postgresql://localhost:5432/nimbus", "tools-local")).isEmpty();
        assertThat(LaptopPassword.warning("jdbc:postgresql://127.0.0.1:5432/nimbus", "tools-local")).isEmpty();
        assertThat(LaptopPassword.warning("jdbc:postgresql://host.docker.internal:5432/nimbus", "tools-local")).isEmpty();
        assertThat(LaptopPassword.warning("jdbc:postgresql://db.example.com:5432/nimbus", "a-real-secret")).isEmpty();
    }

}
