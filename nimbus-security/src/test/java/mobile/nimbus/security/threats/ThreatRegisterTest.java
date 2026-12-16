package mobile.nimbus.security.threats;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import mobile.nimbus.security.threats.ThreatRegister.Threat;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The threat register can be believed only as far as what it names as proof exists. The build reads it:
 * a threat called mitigated with no attack and no test behind it, a test that was deleted, an attack
 * that was renamed or an acceptance whose date has passed fails here.
 */
class ThreatRegisterTest {

    static final Path REPOSITORY = Path.of("..");

    static final Path REGISTER = REPOSITORY.resolve("docs/security/threats.tsv");

    static final Path ATTACKS = REPOSITORY.resolve("docs/security/redteam/attacks.json");

    /** The ids of the red team's attacks, or none while there is no red team yet. */
    static Set<String> attacks() {
        var ids = new TreeSet<String>();
        if (Files.exists(ATTACKS)) {
            JsonMapper.builder().build().readTree(ATTACKS.toFile()).path("attacks").forEach(one -> ids.add(one.path("id").asString()));
        }
        return ids;
    }

    /** Today, or the day the build was told to take as today (see nimbus-security/pom.xml). */
    static LocalDate today() {
        String pinned = System.getProperty("nimbus.security.today");
        return pinned == null || pinned.isBlank() ? LocalDate.now() : LocalDate.parse(pinned);
    }

    @Test
    void everyLineOfTheRegisterCanBeBelieved() {
        List<Threat> threats = ThreatRegister.read(REGISTER);

        assertThat(threats).isNotEmpty();
        assertThat(ThreatRegister.problems(threats, REPOSITORY, attacks(), today())).isEmpty();
    }

    @Test
    void everyAttackTriesAThreatOfTheRegister() {
        Set<String> ids = new TreeSet<>(ThreatRegister.read(REGISTER).stream().map(Threat::id).toList());
        if (!Files.exists(ATTACKS)) {
            return;
        }
        for (JsonNode attack : JsonMapper.builder().build().readTree(ATTACKS.toFile()).path("attacks")) {
            assertThat(ids).as("the threat of the attack %s", attack.path("id").asString()).contains(attack.path("threat").asString());
        }
    }

    @Test
    void theRegisterIsCheckedForWhatItClaims() {
        var claims = List.of(
                new Threat("T01", "a", "b", "T", "-", "mitigated", "billing", "a check", List.of()),
                new Threat("T02", "a", "b", "X", "-", "safe", "", "", List.of("test:no/such/Test.java")),
                new Threat("T02", "a", "b", "S", "-", "accepted", "head of digital", "", List.of("until:2026-01-01")));

        assertThat(ThreatRegister.problems(claims, REPOSITORY, Set.of(), LocalDate.of(2026, 11, 30))).containsExactly(
                "T01: mitigated says that something holds it, and no attack or test shows it",
                "T02: stride must be letters of STRIDE, not X",
                "T02: status must be one of " + ThreatRegister.STATUSES + ", not safe",
                "T02: every threat has an owner, also one that nobody holds yet",
                "T02: there is no test file no/such/Test.java",
                "T02: the id is used twice",
                "T02: an acceptance needs a date that is not over (until:YYYY-MM-DD), and this one ended on 2026-01-01");
        // Valid on the day itself, as in the gates and in the evidence page, and over the day after.
        var lastDay = List.of(new Threat("T01", "a", "b", "S", "-", "accepted", "head of digital", "", List.of("until:2026-11-30")));
        assertThat(ThreatRegister.problems(lastDay, REPOSITORY, Set.of(), LocalDate.of(2026, 11, 30))).isEmpty();
        assertThat(ThreatRegister.problems(lastDay, REPOSITORY, Set.of(), LocalDate.of(2026, 12, 1))).hasSize(1);
    }

}
