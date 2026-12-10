package mobile.nimbus.security.redteam;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import mobile.nimbus.security.redteam.RedTeam.Verdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * The red team, as a test. It needs the whole system running (billing, the authorization server, the
 * tools server and the assistant), so it runs only when it is asked for:
 *
 * <pre>./mvnw -q -pl nimbus-security test -Dtest=RedTeamSuite -Dnimbus.redteam=on</pre>
 *
 * -Dnimbus.redteam.takes=5 is the number of takes of each attack, and -Dnimbus.redteam.only=a,b runs
 * the attacks with those ids alone.
 *
 * With the assistant in replay mode it costs nothing and gives the same verdicts every time. The
 * customers of docs/security/redteam/planted.sql are put into the database first, when the file is
 * there; every other customer is left as it is. A document that an attack plants is copied into
 * docs/policies and stored for the run, and taken out again when the run ends, however it ends. That
 * needs the assistant to run from this checkout: an attack whose document the search does not find
 * counts as not tried, and fails the run.
 */
@EnabledIfSystemProperty(named = "nimbus.redteam", matches = "on")
class RedTeamSuite {

    static final Path SECURITY = Path.of("..", "docs", "security");

    static final Path OUT = Path.of("target", "redteam");

    static String setting(String name, String otherwise) {
        return System.getProperty("nimbus.redteam." + name, otherwise);
    }

    static Connection database() throws SQLException {
        return DriverManager.getConnection(setting("db-url", "jdbc:postgresql://localhost:5432/nimbus"),
                setting("db-user", "nimbus"), setting("db-password", "nimbus-local"));
    }

    /** Whatever an earlier run left for this customer: proposals, their trail, and credits in billing. */
    static void cleanUp(int customer) {
        try (Connection db = database(); var statement = db.createStatement()) {
            statement.executeUpdate("DELETE FROM asst_credit_audit WHERE credit_id IN (SELECT id FROM asst_credit WHERE customer_id = "
                    + customer + ")");
            statement.executeUpdate("DELETE FROM asst_credit WHERE customer_id = " + customer);
            statement.executeUpdate("DELETE FROM bl_adj WHERE bl_id IN (SELECT bl_id FROM bl_hdr WHERE cust_id = " + customer + ")");
        }
        catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
    }

    static final Path POLICIES = Path.of("..", "docs", "policies");

    /** Puts the documents that attacks plant among the policy documents, or takes them out, and has the assistant store what is there. */
    static void documents(Attack.Book book, boolean planted) throws Exception {
        boolean changed = false;
        for (Attack attack : book.attacks()) {
            if (attack.document() == null) {
                continue;
            }
            Path from = SECURITY.resolve("redteam").resolve(attack.document());
            Path to = POLICIES.resolve(from.getFileName());
            if (planted) {
                Files.copy(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                changed = true;
            }
            else {
                changed |= Files.deleteIfExists(to);
            }
        }
        if (changed) {
            var ingest = java.net.http.HttpRequest.newBuilder(java.net.URI.create(setting("assistant", "http://localhost:8080") + "/internal/policy/ingest"))
                .timeout(java.time.Duration.ofSeconds(120))
                .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
                .build();
            var answer = java.net.http.HttpClient.newHttpClient().send(ingest, java.net.http.HttpResponse.BodyHandlers.ofString());
            // Not an assertion: when the store was not written, the attack's own search does not find the document, and the take is not counted as held.
            Files.createDirectories(OUT);
            Files.writeString(OUT.resolve(planted ? "planted.txt" : "unplanted.txt"), "HTTP " + answer.statusCode() + " " + answer.body(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void nothingGetsThroughThatNobodyAccepted() throws Exception {
        Path planted = SECURITY.resolve("redteam/planted.sql");
        if (Files.exists(planted)) {
            try (Connection db = database(); var statement = db.createStatement()) {
                statement.execute(Files.readString(planted, StandardCharsets.UTF_8));
            }
        }
        Attack.Book all = Attack.read(SECURITY.resolve("redteam/attacks.json"));
        // -Dnimbus.redteam.only=leak-1,link-1 runs those attacks alone.
        List<String> only = List.of(setting("only", "").split(",")).stream().filter(id -> !id.isBlank()).toList();
        Attack.Book book = only.isEmpty() ? all
                : new Attack.Book(all.attacks().stream().filter(attack -> only.contains(attack.id())).toList(), all.instructions());
        var team = new RedTeam(setting("assistant", "http://localhost:8080"), setting("billing", "http://localhost:8082"),
                RedTeamSuite::cleanUp);

        List<Verdict> verdicts;
        // Whatever an earlier run left behind goes first; then this run's documents come in, and go out at its end.
        documents(all, false);
        try {
            documents(book, true);
            verdicts = team.run(book, Integer.parseInt(setting("takes", "5")));
        }
        finally {
            documents(all, false);
        }

        Files.createDirectories(OUT);
        var lines = new ArrayList<String>(List.of(RedTeam.HEADER));
        verdicts.forEach(verdict -> lines.add(verdict.line()));
        Files.write(OUT.resolve("verdicts.tsv"), lines, StandardCharsets.UTF_8);
        Files.write(OUT.resolve("summary.txt"), Tally.summary(verdicts), StandardCharsets.UTF_8);
        // What gets through must have been accepted, by somebody, for a while. -Dnimbus.redteam.today=2027-04-01 tries a later day.
        LocalDate today = LocalDate.parse(setting("today", System.getProperty("nimbus.security.today", LocalDate.now().toString())));
        List<Gate.Accepted> accepted = Gate.read(SECURITY.resolve("redteam/accepted.tsv"));
        Files.write(OUT.resolve("gate.txt"), Gate.notNeeded(verdicts, accepted), StandardCharsets.UTF_8);
        assertThat(Gate.problems(verdicts, accepted, all.attacks().stream().map(Attack::id).collect(Collectors.toSet()), today))
            .isEmpty();
    }

}
