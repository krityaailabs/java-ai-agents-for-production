package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.loop.McpWire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Section 17: a credit run is written down before every model call. The process "dies" in these
 * tests by an Error thrown from the place where the run is written: nothing of ours catches it,
 * as nothing of ours runs after a process is killed. Then another execution takes the run over.
 */
class CheckpointTest {

    /** What a dead process leaves: nothing after this line runs. */
    static final class Killed extends Error {
    }

    final ContractStandIn server = ContractStandIn.start();

    final Played played = new Played();

    final DriverManagerDataSource database = TestDatabase.fresh();

    final JdbcClient jdbc = JdbcClient.create(this.database);

    final Credits credits = TestDatabase.credits(this.database);

    final Runs runs = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2));

    final CreditAgent agent = new CreditAgent(this.played.model,
            new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
            new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                    Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                    6, 6000, Duration.ofSeconds(20)),
            this.credits, this.runs, TestDatabase.handOvers(), TestDatabase.switches());

    final UnfinishedRuns takeover = new UnfinishedRuns(this.runs, this.agent, 3, TestDatabase.switches());

    @AfterEach
    void stopServer() {
        this.server.close();
    }

    /** The lease of every run is over: the instance that held it died a while ago. */
    void leasesRunOut() {
        this.jdbc.sql("UPDATE asst_run SET lease_until = ?").param(java.sql.Timestamp.from(Instant.now().minusSeconds(1))).update();
    }

    @Test
    void aRunIsWrittenDownBeforeEveryModelCallAndEndsWithItsAnswerAndWithoutItsConversation() {
        this.played.replies.add(Played.asks("call_1", "recentBills", "{\"count\":1}"));
        this.played.replies.add(Played.words("Your last bill is ₹1,249.62. It has no charge I can take back for you."));

        var handled = this.agent.handle(1042, TestDatabase.typed("Take something off my bill."), event -> {
        });

        assertThat(handled.run().stop()).isEqualTo(StopReason.ANSWERED);
        // There is one row for the run, and it is closed. What the model was told is gone from it; the answer is kept.
        List<Map<String, Object>> rows = this.jdbc.sql("SELECT status, state, attempts, stop, answer FROM asst_run").query().listOfRows();
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.get("STATUS")).isEqualTo("ENDED");
            assertThat(row.get("STATE")).isEqualTo("");
            assertThat(row.get("ATTEMPTS")).isEqualTo(1);
            assertThat(row.get("ANSWER")).asString().startsWith("Your last bill is");
        });
    }

    @Test
    void aRunWhoseProcessDiedAfterAWriteGoesOnFromThatWriteAndTheModelCallBeforeItIsNotMadeAgain() {
        Runs dying = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2)) {
            int writes;

            @Override
            void save(String runId, int customerId, String run, String owner) {
                super.save(runId, customerId, run, owner);
                // The second write is the run after its first step: the bill was read. Then the process dies.
                if (++this.writes == 2) {
                    throw new Killed();
                }
            }
        };
        CreditAgent first = new CreditAgent(this.played.model,
                new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
                new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                        Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                        6, 6000, Duration.ofSeconds(20)),
                this.credits, dying, TestDatabase.handOvers(), TestDatabase.switches());
        this.played.looksAndProposes(Played.ROAMING);
        assertThatThrownBy(() -> first.handle(1042, TestDatabase.typed("Take the roaming pack off my bill. I did not travel."), event -> {
        })).isInstanceOf(Killed.class);
        assertThat(this.played.sent).hasSize(1);
        String runId = this.jdbc.sql("SELECT id FROM asst_run").query(String.class).single();

        // Before its lease is over, nobody takes it over.
        this.takeover.pass();
        assertThat(this.played.sent).hasSize(1);
        leasesRunOut();
        this.takeover.pass();

        // One model call more, not two: the first one's result was in what was written. And one proposal.
        assertThat(this.played.sent).hasSize(2);
        assertThat(this.runs.find(runId).orElseThrow().status()).isEqualTo("WAITING");
        assertThat(this.runs.find(runId).orElseThrow().attempts()).isEqualTo(2);
        assertThat(this.credits.find(runId).orElseThrow().status()).isEqualTo(Credits.WAITING);
    }

    @Test
    void aRunWhoseProcessDiedBeforeItsWriteDoesTheLastStepAgainAndProposesOnce() {
        Runs dying = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2)) {
            int writes;

            @Override
            void save(String runId, int customerId, String run, String owner) {
                // The second write never happens: the process died while the tool ran, after the model asked for it.
                if (++this.writes == 2) {
                    throw new Killed();
                }
                super.save(runId, customerId, run, owner);
            }
        };
        CreditAgent first = new CreditAgent(this.played.model,
                new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
                new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                        Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                        6, 6000, Duration.ofSeconds(20)),
                this.credits, dying, TestDatabase.handOvers(), TestDatabase.switches());
        this.played.replies.add(Played.asks("call_1", "recentBills", "{\"count\":1}"));
        assertThatThrownBy(() -> first.handle(1042, TestDatabase.typed("Take the roaming pack off my bill. I did not travel."), event -> {
        })).isInstanceOf(Killed.class);
        int toolCallsBefore = this.server.calls.size();

        this.played.looksAndProposes(Played.ROAMING);
        leasesRunOut();
        this.takeover.pass();

        // What came after the last write was done again: the first model call, and the tool it asked for.
        assertThat(this.played.sent).hasSize(3);
        assertThat(this.server.calls.subList(toolCallsBefore, this.server.calls.size()))
            .extracting(call -> call.path("name").asString()).containsExactly("recentBills", "proposeCredit");
        String runId = this.jdbc.sql("SELECT id FROM asst_run").query(String.class).single();
        assertThat(this.credits.find(runId).orElseThrow().status()).isEqualTo(Credits.WAITING);
    }

    @Test
    void anExecutionThatWasTakenOverWritesNothingMore() {
        String owner = Runs.newOwner();
        this.runs.save("run-9", 1042, "{\"format\":1}", owner);
        leasesRunOut();
        List<Runs.Kept> taken = this.runs.takeOver(Instant.now(), 5);
        assertThat(taken).singleElement().satisfies(kept -> assertThat(kept.owner()).isNotEqualTo(owner));

        // The slow one wakes up: it may neither write its next step nor end the run.
        assertThatThrownBy(() -> this.runs.save("run-9", 1042, "{\"format\":1,\"later\":true}", owner)).isInstanceOf(Runs.TakenOver.class);
        assertThat(this.runs.ended("run-9", owner, CreditAgent.notAnswered())).isFalse();
        assertThat(this.runs.find("run-9").orElseThrow().state()).isEqualTo("{\"format\":1}");
        assertThat(this.runs.find("run-9").orElseThrow().status()).isEqualTo("RUNNING");
    }

    @Test
    void aRunThatIsTakenOverTooOftenIsEndedWithOurSentence() {
        this.runs.save("run-8", 1042, "this is not a run", Runs.newOwner());
        for (int n = 0; n < 4; n++) {
            leasesRunOut();
            this.takeover.pass();
        }

        Runs.Kept kept = this.runs.find("run-8").orElseThrow();
        assertThat(kept.status()).isEqualTo("ENDED");
        assertThat(kept.stop()).isEqualTo("BROKEN");
        assertThat(kept.answer()).isEqualTo(CreditAgent.NOT_ANSWERED);
        assertThat(kept.attempts()).isEqualTo(4);
    }

    @Test
    void aRunThatProposesASecondTimeUnderItsOwnNameIsTheSameProposal() {
        String first = this.credits.park(CreditsTest.parked("run-7", 1042));
        String again = this.credits.park(CreditsTest.parked("run-7", 1042));

        assertThat(again).isEqualTo(first);
        assertThat(this.jdbc.sql("SELECT count(*) FROM asst_credit").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void anExecutionThatWasTakenOverStopsWithoutAnAnswerOfItsOwn() {
        Runs overtaken = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2)) {
            int writes;

            @Override
            void save(String runId, int customerId, String run, String owner) {
                super.save(runId, customerId, run, owner);
                // After its first write the run is taken over, as when this execution was slower than its lease.
                if (++this.writes == 1) {
                    CheckpointTest.this.jdbc.sql("UPDATE asst_run SET owner = 'someone else'").update();
                }
            }
        };
        CreditAgent slow = new CreditAgent(this.played.model,
                new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
                new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                        Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                        6, 6000, Duration.ofSeconds(20)),
                this.credits, overtaken, TestDatabase.handOvers(), TestDatabase.switches());
        this.played.looksAndProposes(Played.ROAMING);

        // Not an answer: the other execution gives that. And the row is still the other one's.
        assertThatThrownBy(() -> slow.handle(1042, TestDatabase.typed("Take the roaming pack off my bill. I did not travel."), event -> {
        })).isInstanceOf(mobile.nimbus.assistant.loop.Checkpoints.Lost.class);
        assertThat(this.jdbc.sql("SELECT owner, status FROM asst_run").query().singleRow()).containsEntry("OWNER", "someone else")
            .containsEntry("STATUS", "RUNNING");
    }

    @Test
    void aRunThatDiedBeforeItsFirstWriteIsEndedWithASentenceThatSaysSo() {
        // Started under an app's key, as lecture 17.10 does, and never written down.
        this.runs.start("run-6", 1042, "app-1", "a-fingerprint", Runs.newOwner());
        leasesRunOut();

        this.takeover.pass();

        Runs.Kept kept = this.runs.find("run-6").orElseThrow();
        assertThat(kept.status()).isEqualTo("ENDED");
        assertThat(kept.answer()).isEqualTo(CreditAgent.NOT_ANSWERED);
        assertThat(this.played.sent).isEmpty();
    }

    @Test
    void anExecutionThatWasTakenOverDuringItsLastStepGivesNoAnswerEither() {
        Runs overtaken = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2)) {
            int writes;

            @Override
            void save(String runId, int customerId, String run, String owner) {
                super.save(runId, customerId, run, owner);
                // After its last write, before its last model call, the run is taken over.
                if (++this.writes == 2) {
                    CheckpointTest.this.jdbc.sql("UPDATE asst_run SET owner = 'someone else'").update();
                }
            }
        };
        CreditAgent slow = new CreditAgent(this.played.model,
                new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
                new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                        Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                        6, 6000, Duration.ofSeconds(20)),
                this.credits, overtaken, TestDatabase.handOvers(), TestDatabase.switches());
        this.played.looksAndProposes(Played.ROAMING);

        // The run reaches its end, and still does not answer: its row belongs to the other execution.
        assertThatThrownBy(() -> slow.handle(1042, TestDatabase.typed("Take the roaming pack off my bill. I did not travel."), event -> {
        })).isInstanceOf(Runs.TakenOver.class);
        assertThat(this.jdbc.sql("SELECT status FROM asst_run").query(String.class).single()).isEqualTo("RUNNING");
    }

    @Test
    void aRunWhoseProposalWasParkedBeforeItsInstanceDiedWaitsAndAsksNoModelAgain() {
        this.credits.park(CreditsTest.parked("run-5", 1042));
        this.runs.save("run-5", 1042, "this is not a run", Runs.newOwner());
        leasesRunOut();

        this.takeover.pass();

        assertThat(this.runs.find("run-5").orElseThrow().status()).isEqualTo("WAITING");
        assertThat(this.played.sent).isEmpty();
    }

    @Test
    void aRunTakenOverTooOftenWhoseProposalWasParkedWaitsAndIsNotToldNothingChanged() {
        this.credits.park(CreditsTest.parked("run-4", 1042));
        this.runs.save("run-4", 1042, "this is not a run", Runs.newOwner());
        // Taken over three times already, as if every execution had died after parking.
        this.jdbc.sql("UPDATE asst_run SET attempts = 3 WHERE id = 'run-4'").update();
        leasesRunOut();

        this.takeover.pass();

        Runs.Kept kept = this.runs.find("run-4").orElseThrow();
        assertThat(kept.status()).isEqualTo("WAITING");
        assertThat(kept.answer()).isNotEqualTo(CreditAgent.NOT_ANSWERED);
        assertThat(this.played.sent).isEmpty();
    }

    @Test
    void whileTheCreditAgentIsSwitchedOffAnUnfinishedRunStaysAsItIsAndNoAttemptIsCounted() {
        Runs dying = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2)) {
            int writes;

            @Override
            void save(String runId, int customerId, String run, String owner) {
                super.save(runId, customerId, run, owner);
                if (++this.writes == 2) {
                    throw new Killed();
                }
            }
        };
        var switches = TestDatabase.switches();
        CreditAgent first = new CreditAgent(this.played.model,
                new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
                new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                        Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                        6, 6000, Duration.ofSeconds(20)),
                this.credits, dying, TestDatabase.handOvers(), switches);
        var job = new UnfinishedRuns(this.runs, this.agent, 3, switches);
        this.played.looksAndProposes(Played.ROAMING);
        assertThatThrownBy(() -> first.handle(1042, TestDatabase.typed("Take the roaming pack off my bill. I did not travel."), event -> {
        })).isInstanceOf(Killed.class);
        String runId = this.jdbc.sql("SELECT id FROM asst_run").query(String.class).single();
        String status = this.runs.find(runId).orElseThrow().status();
        leasesRunOut();

        switches.press(mobile.nimbus.assistant.guard.Switches.CREDITS, false, "Proposals look wrong.", "ops.lead");
        job.pass();
        job.pass();
        job.pass();
        job.pass();

        // Four passes, more than the attempts a run has: it was not taken over, not counted, and not given up.
        assertThat(this.played.sent).hasSize(1);
        assertThat(this.runs.find(runId).orElseThrow().attempts()).isEqualTo(1);
        assertThat(this.runs.find(runId).orElseThrow().status()).isEqualTo(status);

        switches.press(mobile.nimbus.assistant.guard.Switches.CREDITS, true, "Looked at; it was nothing.", "ops.lead");
        job.pass();

        // Switched on again, the run goes on from where it was written down, and proposes once.
        assertThat(this.played.sent).hasSize(2);
        assertThat(this.runs.find(runId).orElseThrow().status()).isEqualTo("WAITING");
        assertThat(this.credits.find(runId).orElseThrow().status()).isEqualTo(Credits.WAITING);
    }
}
