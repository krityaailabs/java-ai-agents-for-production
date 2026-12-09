package mobile.nimbus.assistant.loop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import mobile.nimbus.assistant.guard.HandOvers;
import mobile.nimbus.assistant.guard.HandOvers.HandOver;
import mobile.nimbus.assistant.guard.SelfServiceRules;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * "I have passed your question on to an adviser" is a claim of an action. Until section 21 no code took it: the
 * sentence left, and nobody had the question. Here the row is written before the answer leaves, or the sentence does not leave.
 */
class HandedOverTest {

    final JdbcClient jdbc = database();

    final HandOvers handOvers = new HandOvers(this.jdbc);

    static JdbcClient database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        return JdbcClient.create(source);
    }

    AgentLoop loop(Model model) {
        return new AgentLoop(model, List.of(), ApprovalTest.BUDGET, Set.of(), true, "Answer questions about bills.",
                one -> "An adviser will decide.", new SelfServiceRules(this.handOvers));
    }

    @Test
    void anAnswerThatSaysItIsPassedOnLeavesWithItsRowWritten() {
        String promise = "I can’t check why this bill is higher. I’ll pass this on to an adviser.";

        Run run = loop((instructions, conversation, tools, timeout) -> RulesTest.says(promise))
            .run("run-7", 1042, "Why is my bill higher this month?", event -> {
            });

        assertThat(run.stop()).isEqualTo(StopReason.ANSWERED);
        assertThat(run.answer()).isEqualTo(promise);
        assertThat(this.handOvers.open()).singleElement().satisfies(one -> {
            assertThat(one.runId()).isEqualTo("run-7");
            assertThat(one.customerId()).isEqualTo(1042);
            assertThat(one.question()).isEqualTo("Why is my bill higher this month?");
            assertThat(one.answer()).isEqualTo(promise);
            assertThat(one.why()).isEqualTo("ANSWERED");
            assertThat(one.closedBy()).isNull();
        });
    }

    @Test
    void aRunThatBreaksPromisesAnAdviserInOurOwnSentenceAndThatPromiseIsKeptToo() {
        Run run = loop((instructions, conversation, tools, timeout) -> {
            throw new IllegalStateException("a bug in a move");
        }).run(1042, "Is my bill paid?", event -> {
        });

        assertThat(run.stop()).isEqualTo(StopReason.BROKEN);
        assertThat(run.answer()).isEqualTo(AgentLoop.HANDED_OVER);
        // A question to the self-service assistant has no name of its own; its row has one.
        assertThat(this.handOvers.open()).singleElement().satisfies(one -> {
            assertThat(one.why()).isEqualTo("BROKEN");
            assertThat(one.runId()).isNotBlank();
            assertThat(one.question()).isEqualTo("Is my bill paid?");
        });
    }

    @Test
    void anAnswerThatPromisesNothingWritesNothing() {
        Run run = loop((instructions, conversation, tools, timeout) -> RulesTest.says("I cannot pass this on to an adviser from here."))
            .run("run-8", 1042, "Talk to a person.", event -> {
            });

        assertThat(run.answer()).startsWith("I cannot pass");
        assertThat(this.handOvers.open()).isEmpty();
    }

    @Test
    void whenTheRowCannotBeWrittenTheCustomerDoesNotReadThatItWasPassedOn() {
        this.jdbc.sql("DROP TABLE asst_handover").update();

        Run run = loop((instructions, conversation, tools, timeout) -> RulesTest.says("I’ll pass this on to an adviser."))
            .run("run-9", 1042, "Why is my bill higher?", event -> {
            });

        assertThat(run.answer()).isEqualTo(AgentLoop.NOT_PASSED_ON);
        // And our own sentence for this case promises nothing, by the same reading.
        assertThat(mobile.nimbus.assistant.guard.Answers.saysPassedOn(run.answer())).isFalse();
        assertThat(mobile.nimbus.assistant.guard.Answers.NO_ACTION_CLAIMED.brokenBy(run.answer())).isFalse();
    }

    @Test
    void aRunThatEndsTwiceAfterATakeoverHasOneRow() {
        for (int n = 0; n < 2; n++) {
            loop((instructions, conversation, tools, timeout) -> RulesTest.says("I’ll pass this on to an adviser."))
                .run("run-10", 1042, "Why is my bill higher?", event -> {
                });
        }

        assertThat(this.handOvers.open()).hasSize(1);
    }

    @Test
    void anAdviserClosesItOnceAndTheNameStays() {
        loop((instructions, conversation, tools, timeout) -> RulesTest.says("I’ll pass this on to an adviser."))
            .run("run-11", 1042, "Why is my bill higher?", event -> {
            });
        HandOver open = this.handOvers.open().getFirst();

        assertThat(this.handOvers.close(open.id(), "asha", "Called the customer; the roaming pack explains it.", Instant.now())).isTrue();
        assertThat(this.handOvers.close(open.id(), "ravi", "Mine now.", Instant.now())).isFalse();

        assertThat(this.handOvers.open()).isEmpty();
        assertThat(this.handOvers.find(open.id())).get().satisfies(closed -> {
            assertThat(closed.status()).isEqualTo("CLOSED");
            assertThat(closed.closedBy()).isEqualTo("asha");
            assertThat(closed.closedNote()).startsWith("Called the customer");
        });
    }

}
