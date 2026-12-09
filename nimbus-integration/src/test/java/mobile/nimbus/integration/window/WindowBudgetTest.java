package mobile.nimbus.integration.window;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.integration.letters.StubAgent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Ten model calls a window: the job stops after two chunks, and the next window with the same parameters goes on. */
@Testcontainers
@ActiveProfiles("window")
@DirtiesContext
@SpringBootTest(properties = { "spring.batch.job.enabled=false", "nimbus.window.max-model-calls=10" })
class WindowBudgetTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("pgvector/pgvector:0.8.1-pg17");

    static final StubAgent AGENT = StubAgent.start();

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry properties) {
        properties.add("nimbus.letters.assistant", AGENT::address);
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Autowired
    JobOperator operator;

    @Autowired
    Job backlog;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TriageInTheWindow agent;

    @BeforeEach
    void emptyTable() {
        this.jdbc.sql("DELETE FROM int_letter_triage").update();
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"general","customerId":null,"billId":null,"question":"","dropped":[]}""");
    }

    JobExecution window(String name) throws Exception {
        return this.operator.start(this.backlog, new JobParametersBuilder().addString("window", name).toJobParameters());
    }

    int rows() {
        return this.jdbc.sql("SELECT count(*) FROM int_letter_triage").query(Integer.class).single();
    }

    @Test
    void threeWindowsWithTheSameParametersSortTheBacklogOnceBetweenThem() throws Exception {
        int before = this.agent.calls.get();

        JobExecution first = window("night");
        int afterFirst = this.agent.calls.get() - before;
        int rowsAfterFirst = rows();
        JobExecution second = window("night");
        JobExecution third = window("night");

        assertThat(first.getStatus()).isEqualTo(BatchStatus.STOPPED);
        assertThat(afterFirst).isEqualTo(10);
        assertThat(rowsAfterFirst).isEqualTo(10);
        assertThat(second.getStatus()).isEqualTo(BatchStatus.STOPPED);
        assertThat(third.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        // The same three windows' worth of requests as one window without a limit: nothing was asked twice.
        assertThat(this.agent.calls.get() - before).isEqualTo(25);
        assertThat(rows()).isEqualTo(24);
        assertThat(first.getJobInstanceId()).isEqualTo(third.getJobInstanceId());
    }
}
