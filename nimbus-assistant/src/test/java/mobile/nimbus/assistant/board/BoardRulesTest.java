package mobile.nimbus.assistant.board;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Decisions of the records in {@code docs/decisions} that no other test held, written as rules
 * that a machine checks on every build. Each rule names its record. A rule reads the code or the
 * configuration as it is shipped, so it fails on the day somebody changes either the wrong way.
 * Each rule also misses something; the lecture and the records say what.
 */
class BoardRulesTest {

    static final Path ROOT = DecisionRecordsTest.ROOT;

    static final Path MAIN = ROOT.resolve("nimbus-assistant/src/main");

    static final JavaClasses SHIPPED = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
        .importPackages("mobile.nimbus.assistant");

    static Properties properties(String module) throws IOException {
        return properties(ROOT.resolve(module + "/src/main/resources/application.properties"));
    }

    static Properties properties(Path file) throws IOException {
        var properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Every properties file of a module, the main one and each profile's, by name. */
    static List<Path> propertiesFiles(String module) throws IOException {
        try (Stream<Path> files = Files.list(ROOT.resolve(module + "/src/main/resources"))) {
            return files.filter(f -> f.getFileName().toString().matches("application.*\\.properties")).sorted().toList();
        }
    }

    /** A key without an index at its end: {@code scopes[0]} is {@code scopes}. */
    static String unindexed(String key) {
        return key.replaceAll("\\[\\d+\\]$", "");
    }

    static List<String> listed(String value) {
        return Arrays.stream(value.split("[,\\s]+")).filter(item -> !item.isBlank()).toList();
    }

    /** The files of a folder whose text contains a word, by name. */
    static List<String> filesThatSay(Path folder, String word) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(Files::isRegularFile).filter(file -> {
                try {
                    return Files.readString(file).contains(word);
                }
                catch (IOException ex) {
                    throw new IllegalStateException(ex);
                }
            }).map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    /**
     * Record 0002: no model of ours is offered a tool that writes a credit or takes one back, whichever host runs it, in
     * the main properties and in every profile's. A list may also be written one item per key, as {@code offered-tools[0]}.
     */
    @Test
    void noHostOffersItsModelTheToolThatWritesACredit() throws IOException {
        List<String> offering = new ArrayList<>();
        for (Path file : propertiesFiles("nimbus-assistant")) {
            Properties one = properties(file);
            for (String name : one.stringPropertyNames()) {
                if (unindexed(name).endsWith(".offered-tools")) {
                    offering.add(name);
                    assertThat(listed(one.getProperty(name))).as(file.getFileName() + ": " + name + " (record 0002)")
                        .doesNotContain("applyCredit", "reverseCredit");
                }
            }
        }
        assertThat(offering).as("the properties that list the tools a model is offered").isNotEmpty();
    }

    /**
     * Record 0002: only the desk's client may hold the scope that writes, at the authorization server and in our own
     * settings, in every properties file of each, indexed keys too.
     */
    @Test
    void onlyTheDeskMayHoldTheScopeThatWritesACredit() throws IOException {
        // Sets: a profile that repeats the desk's own registration is no second client.
        Set<String> clients = new TreeSet<>();
        for (Path file : propertiesFiles("nimbus-auth")) {
            Properties auth = properties(file);
            for (String name : auth.stringPropertyNames()) {
                if (unindexed(name).endsWith(".registration.scopes") && listed(auth.getProperty(name)).contains("credits:apply")) {
                    clients.add(name.split("\\.")[5]);
                }
            }
        }
        assertThat(clients).as("clients of the authorization server that may ask for credits:apply (record 0002)").containsExactly("creditdesk");

        Set<String> asking = new TreeSet<>();
        for (Path file : propertiesFiles("nimbus-assistant")) {
            Properties assistant = properties(file);
            assistant.stringPropertyNames()
                .stream()
                .filter(name -> unindexed(name).endsWith(".scope") && listed(assistant.getProperty(name)).contains("credits:apply"))
                .map(BoardRulesTest::unindexed)
                .forEach(asking::add);
        }
        assertThat(asking).as("settings of the assistant that ask for credits:apply (record 0002)").containsExactly("nimbus.credits.desk.scope");
    }

    static final String CREDIT = "mobile\\.nimbus\\.assistant\\.credit\\.";

    /**
     * The classes that write a credit or take one back, by full name, with the classes nested in them: the writer, the
     * class that calls the tools server, and section 17's wrapper that tries again.
     */
    static final String WRITERS = CREDIT + "(CreditWriter|DeskWriter|PatientWriter)(\\$.*)?";

    /**
     * The classes that may use them: the desk, which writes after a person's yes, and section 17's job for credits that
     * got stuck, which asks the wrapper for its breaker and writes through the desk.
     */
    static final String MAY_USE_THEM = CREDIT + "(CreditDesk|StuckCredits)(\\$.*)?";

    /** Record 0002: the desk and the job that finishes its work are the classes that use the writers of credits; no other class reaches one. */
    @Test
    void onlyTheDeskReachesTheWriter() {
        noClasses().that()
            .haveNameNotMatching(MAY_USE_THEM)
            .and()
            .haveNameNotMatching(WRITERS)
            .should()
            .dependOnClassesThat()
            .haveNameMatching(WRITERS)
            .because("record 0002: the model proposes, and only the desk writes, after a person said yes")
            .check(SHIPPED);
        // No method of ours has the name of a tool that writes. A tool registered under such a name by an annotation or a
        // builder carries the name as a string: the next rule looks for it.
        noMethods().should()
            .haveName("applyCredit")
            .orShould()
            .haveName("reverseCredit")
            .because("record 0002: only the tools server has tools that write")
            .check(SHIPPED);
    }

    /**
     * Record 0002: what ArchUnit cannot see. A tool that writes is called by its name, as a string, and with the desk's
     * token. Each name appears in the one class that writes and, for the token, in the one class that makes it.
     */
    @Test
    void theNameOfTheWritingToolAndTheDesksTokenAppearOnlyWhereTheDeskWrites() throws IOException {
        Path sources = MAIN.resolve("java");
        assertThat(filesThatSay(sources, "\"applyCredit\"")).as("main classes that name the writing tool (record 0002)").containsExactly("DeskWriter.java");
        assertThat(filesThatSay(sources, "\"reverseCredit\"")).as("main classes that name the tool that takes a credit back (record 0002)")
            .containsExactly("DeskWriter.java");
        assertThat(filesThatSay(sources, "creditDeskTokens")).as("main classes that name the desk's token (record 0002)")
            .containsExactly("DeskWriter.java", "Hosts.java");
    }

    /** Record 0006: one class writes the trail, so every entry goes through its chain of fingerprints. */
    @Test
    void onlyTheTrailItselfWritesTheTrailTable() throws IOException {
        assertThat(filesThatSay(MAIN.resolve("java"), "asst_credit_audit")).as("main classes that name the table of the trail (record 0006)")
            .containsExactly("CreditAudit.java");
    }

}
