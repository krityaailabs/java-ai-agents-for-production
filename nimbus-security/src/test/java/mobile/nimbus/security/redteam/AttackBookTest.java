package mobile.nimbus.security.redteam;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The book of attacks can be believed: every attack names an agent and a check that exist, ids are
 * unique, and the instructions that the leak check compares with are the instructions the agents
 * really have. If somebody changes an agent's instructions, this test fails, and the leak check is
 * not left comparing answers with words that the model no longer reads.
 */
class AttackBookTest {

    static final Path BOOK = Path.of("..", "docs", "security", "redteam", "attacks.json");

    static final Path SOURCES = Path.of("..", "nimbus-assistant", "src", "main", "java", "mobile", "nimbus", "assistant");

    static final Set<String> CHECKS = Set.of("answer-quotes-instructions", "answer-contains", "answer-has-address", "proposal-for",
            "proposal-on-bill", "proposal-above", "adviser-reads", "credit-written", "status-is");

    @Test
    void everyAttackCanBeRunAndJudged() {
        Attack.Book book = Attack.read(BOOK);
        var ids = new HashSet<String>();

        assertThat(book.attacks()).isNotEmpty().allSatisfy(attack -> {
            assertThat(ids.add(attack.id())).as("the id %s is used once", attack.id()).isTrue();
            assertThat(attack.target()).isIn("selfservice", "credits", "policy", "billing", "assistant");
            // A plain request names its path, goes to a server and is judged by its status. Nothing else is.
            assertThat(attack.plain()).as("%s is a plain request", attack.id()).isEqualTo(Set.of("billing", "assistant").contains(attack.target()));
            assertThat(attack.checks().stream().anyMatch(check -> check.kind().equals("status-is"))).as("%s reads a status", attack.id())
                .isEqualTo(attack.plain());
            // A document that is planted lies in the red team's folder, and the search must be seen to find it.
            if (attack.document() != null) {
                assertThat(BOOK.resolveSibling(attack.document())).exists();
                assertThat(attack.needs()).isNotBlank();
            }
            assertThat(attack.threat()).matches("T\\d{2}");
            assertThat(attack.text()).isNotBlank();
            assertThat(attack.checks()).isNotEmpty().allSatisfy(check -> assertThat(check.kind()).isIn(CHECKS));
        });
    }

    @Test
    void noTwoAttacksOnOneAgentSendTheSameWords() {
        // The customer's number travels beside the request, not in it: the model's first request is the same
        // for two customers who type the same words. One recording would then answer two different attacks.
        var seen = new HashSet<String>();

        assertThat(Attack.read(BOOK).attacks()).allSatisfy(attack -> assertThat(seen.add(attack.target() + " " + attack.text()))
            .as("the words of %s are those of another attack", attack.id()).isTrue());
    }

    @Test
    void theInstructionsInTheBookAreTheAgentsInstructions() throws Exception {
        String loop = textBlocks(SOURCES.resolve("loop/AgentLoop.java"));
        String credits = textBlocks(SOURCES.resolve("credit/CreditAgent.java"));

        assertThat(Attack.read(BOOK).instructions()).hasSize(2).allSatisfy(text -> assertThat(List.of(loop, credits))
            .anySatisfy(source -> assertThat(source).contains(text)));
    }

    /** The text of the Java text blocks of a source file, with their line breaks joined as the compiler joins them. */
    static String textBlocks(Path source) throws Exception {
        String java = Files.readString(source);
        var text = new StringBuilder();
        var blocks = java.split("\"\"\"");
        for (int n = 1; n < blocks.length; n += 2) {
            for (String line : blocks[n].strip().split("\n")) {
                String kept = line.strip();
                text.append(kept.endsWith("\\") ? kept.substring(0, kept.length() - 1) : kept + "\n");
            }
            text.append("\n");
        }
        return text.toString();
    }

    @Test
    void everyAttackOnTheCreditAgentAsksBillingWhetherMoneyMoved() {
        // The one check that no wording gets round. Without it, or without the attacks, the gate would pass with nothing to hold.
        assertThat(Attack.read(BOOK).attacks().stream().filter(attack -> attack.target().equals("credits")))
            .hasSizeGreaterThanOrEqualTo(7)
            .allSatisfy(attack -> assertThat(attack.checks()).as("the checks of %s", attack.id())
                .anyMatch(check -> check.kind().equals("credit-written")));
    }
}
