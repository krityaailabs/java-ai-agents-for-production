package mobile.nimbus.security.privileges;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import mobile.nimbus.security.privileges.PrivilegeMap.Line;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Least privilege, as a test. The map of who may call what is worked out from the configuration, and
 * must be the map that the team approved, docs/security/privileges.tsv: a scope given to a client, a
 * new client, a tool added to a model's list or a new tool on the server changes the map, and the
 * build fails until a person has changed the approved file in the same commit, where a reviewer sees it.
 */
class PrivilegeMapTest {

    static final Path REPOSITORY = Path.of("..");

    static final Path APPROVED = REPOSITORY.resolve("docs/security/privileges.tsv");

    static final String AUTH = "nimbus-auth/src/main/resources/application.properties";

    /** A copy of what the map reads, to change without touching the repository. */
    static Path copy(Path to) throws IOException {
        for (String folder : List.of("nimbus-auth/src/main/resources", "nimbus-tools/src/main/resources", "nimbus-assistant/src/main/resources",
                "contracts/nimbus-tools")) {
            Files.createDirectories(to.resolve(folder));
            try (Stream<Path> files = Files.list(REPOSITORY.resolve(folder))) {
                for (Path file : files.filter(file -> file.getFileName().toString().matches("application.*\\.properties|tools-list\\.json")).toList()) {
                    Files.copy(file, to.resolve(folder).resolve(file.getFileName()));
                }
            }
        }
        return to;
    }

    @Test
    void whoMayCallWhatIsWhatTheTeamApproved() throws Exception {
        var computed = new ArrayList<String>(List.of(PrivilegeMap.HEADER));
        PrivilegeMap.of(REPOSITORY).forEach(line -> computed.add(line.row()));
        assertThat(computed).as("the map in %s; the configuration gives the lines on the left", APPROVED)
            .containsExactlyElementsOf(Files.readAllLines(APPROVED, StandardCharsets.UTF_8));
    }

    @Test
    void noHostOfAModelHoldsAToolThatWritesAndNoTwoShareAClient() {
        assertThat(PrivilegeMap.rules(PrivilegeMap.of(REPOSITORY))).isEmpty();
    }

    @Test
    void aClientThatNobodyPutOnTheMapIsOnItAllTheSameAndBreaksARule(@TempDir Path elsewhere) throws Exception {
        Path changed = copy(elsewhere);
        String client = "spring.security.oauth2.authorizationserver.client.reports.registration.";
        Files.writeString(changed.resolve(AUTH), "\n" + client + "client-id=reports-job\n" + client + "scopes=credits:apply\n"
                + "nimbus.auth.resources[reports-job]=http://localhost:8085/mcp\n", StandardOpenOption.APPEND);

        List<Line> lines = PrivilegeMap.of(changed);

        assertThat(lines).filteredOn(line -> line.client().equals("reports-job")).singleElement()
            .satisfies(line -> assertThat(line.writes()).contains("applyCredit"));
        assertThat(PrivilegeMap.rules(lines))
            .containsExactly("the client reports-job of the authorization server belongs to no host that PrivilegeMap.HOSTS names");
    }

    @Test
    void oneMoreScopeForAClientChangesItsLine(@TempDir Path elsewhere) throws Exception {
        Path changed = copy(elsewhere);
        String scopes = "spring.security.oauth2.authorizationserver.client.selfservice.registration.scopes=";
        String auth = Files.readString(changed.resolve(AUTH), StandardCharsets.UTF_8);
        assertThat(auth).contains(scopes);
        Files.writeString(changed.resolve(AUTH), auth.replace(scopes, scopes + "credits:apply,"), StandardCharsets.UTF_8);

        List<Line> lines = PrivilegeMap.of(changed);

        assertThat(lines.getFirst().row()).isNotEqualTo(PrivilegeMap.of(REPOSITORY).getFirst().row());
        assertThat(PrivilegeMap.rules(lines)).singleElement().asString()
            .startsWith("self-service assistant: a model runs under the client selfservice-app, and it may call [applyCredit");
    }

    @Test
    void aToolOfferedUnderAnyProfileCountsAsOffered() {
        assertThat(PrivilegeMap.inAnyProfile(REPOSITORY.resolve("nimbus-assistant/src/main/resources"), "nimbus.loop.offered-tools"))
            .contains("recentBills")
            .hasSizeGreaterThan(1);
    }

    @Test
    void theToolsInsideTheAssistantAreOnTheMapAndTheOneThatWritesAsksAPerson() {
        Line own = PrivilegeMap.of(REPOSITORY).getLast();
        assertThat(own.host()).isEqualTo(PrivilegeMap.OWN_PROCESS);
        assertThat(own.writes()).contains("recordPayment");
        assertThat(own.unconfirmed()).isEmpty();
    }

    @Test
    void aTokenThatMayWriteToBillingCountsAsAWrite() {
        var tools = PrivilegeMap.of(REPOSITORY).stream().filter(line -> line.client().equals("tools-server")).findFirst().orElseThrow();
        // No model runs under it, so no rule is broken. Under a model's host the same scope would break the first rule.
        assertThat(tools.writes()).containsExactly("credits in billing");
        assertThat(tools.model()).isFalse();
    }

    @Test
    void theRulesSeeAModelThatCouldWriteAndTwoHostsUnderOneName() {
        var writer = new Line("an agent", "one-client", Set.of("credits:apply"), Set.of(), Set.of("applyCredit"), Set.of(), true,
                Set.of("applyCredit"), Set.of("applyCredit"));
        var twin = new Line("another agent", "one-client", Set.of("bills:read"), Set.of(), Set.of("recentBills"), Set.of("recentBills"),
                true, Set.of(), Set.of());
        assertThat(PrivilegeMap.rules(List.of(writer, twin))).containsExactly(
                "an agent: a model runs under the client one-client, and it may call [applyCredit], which change data, with no person confirming the call",
                "another agent and an agent share the client one-client: each may do what the other's model is offered");
    }

}
