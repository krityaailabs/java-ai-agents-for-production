package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.ObservationView;
import mobile.nimbus.assistant.access.AccessTokens;
import mobile.nimbus.assistant.loop.ContractStandIn;
import mobile.nimbus.assistant.loop.McpWire;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.meter.Task;
import mobile.nimbus.assistant.meter.TasksInTests;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Section 17's job goes on with a run whose process died. No request is waiting, so no filter opens a
 * task: the job opens one itself, and the model calls of the run are the credits' cost, not nobody's.
 */
class TakenOverRunIsATaskTest {

    static final class Killed extends Error {
    }

    final ObservationRegistry observations = ObservationRegistry.create();

    /** How every task of this test ended. */
    final List<String> ended = new CopyOnWriteArrayList<>();

    final ObservationRegistry before;

    {
        this.observations.observationConfig().observationHandler(new ObservationHandler<Task>() {

            @Override
            public boolean supportsContext(Observation.Context context) {
                return context instanceof Task;
            }

            @Override
            public void onStop(Task task) {
                TakenOverRunIsATaskTest.this.ended.add(task.feature() + " " + task.outcome());
            }
        });
        this.before = TasksInTests.use(this.observations);
    }

    final ContractStandIn server = ContractStandIn.start();

    final Played played = new Played();

    /** For every model call, the feature of the task it was made in, or "none". */
    final List<String> features = new CopyOnWriteArrayList<>();

    final Model model = (instructions, conversation, tools, timeout) -> {
        String feature = "none";
        for (ObservationView at = this.observations.getCurrentObservation(); at != null; at = at.getContextView().getParentObservation()) {
            if (at.getContextView() instanceof Task task) {
                feature = task.feature();
                break;
            }
        }
        this.features.add(feature);
        return this.played.model.call(instructions, conversation, tools, timeout);
    };

    final DriverManagerDataSource database = TestDatabase.fresh();

    final JdbcClient jdbc = JdbcClient.create(this.database);

    final Credits credits = TestDatabase.credits(this.database);

    final Runs runs = new Runs(this.jdbc, new DataSourceTransactionManager(this.database), Duration.ofMinutes(2));

    CreditAgent agent(Runs runs) {
        return new CreditAgent(this.model,
                new McpWire(this.server.url(), Duration.ofSeconds(2), new AccessTokens("a-test-host", "not-used", "bills:read", "http://localhost:9000")),
                new CreditSettings(List.of("recentBills", "proposeCredit"), List.of("proposeCredit"),
                        Map.of("recentBills", ContractStandIn.pinOf("recentBills"), "proposeCredit", ContractStandIn.pinOf("proposeCredit")),
                        6, 6000, Duration.ofSeconds(20)),
                this.credits, runs, TestDatabase.handOvers(), TestDatabase.switches());
    }

    @AfterEach
    void putBack() {
        this.server.close();
        TasksInTests.use(this.before);
    }

    @Test
    void theModelCallsOfARunThatTheJobTakesOverAreCountedForTheCredits() {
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
        this.played.looksAndProposes(Played.ROAMING);
        // This test has no request and no filter, so the first execution has no task. In the service the filter opens it.
        assertThatThrownBy(() -> agent(dying).handle(1042, TestDatabase.typed("Take the roaming pack off my bill. I did not travel."), event -> {
        })).isInstanceOf(Killed.class);
        assertThat(this.features).containsExactly("none");
        this.jdbc.sql("UPDATE asst_run SET lease_until = ?").param(java.sql.Timestamp.from(Instant.now().minusSeconds(1))).update();

        new UnfinishedRuns(this.runs, agent(this.runs), 3, TestDatabase.switches()).pass();

        // The call the job made is inside a task of the credits, and the task ended as the run did: it waits for a person.
        assertThat(this.features).containsExactly("none", "credits");
        assertThat(this.ended).containsExactly("credits waiting");
    }
}
