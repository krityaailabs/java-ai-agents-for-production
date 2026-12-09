package mobile.nimbus.integration.window;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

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
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A request that fails inside a chunk fails the window. The chunk is rolled back, and the restart
 * asks again for every letter of that chunk: here, the sixth and the seventh.
 */
@Testcontainers
@ActiveProfiles("window")
@DirtiesContext
@SpringBootTest(properties = { "spring.batch.job.enabled=false", "nimbus.window.max-model-calls=0" })
class WindowFailedChunkTest {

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
    }

    JobExecution window(String name) throws Exception {
        return this.operator.start(this.backlog, new JobParametersBuilder().addString("window", name).toJobParameters());
    }

    int rows() {
        return this.jdbc.sql("SELECT count(*) FROM int_letter_triage").query(Integer.class).single();
    }

    @Test
    void theRestartAsksAgainForTheLettersOfTheFailedChunk() throws Exception {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"general","customerId":null,"billId":null,"question":"","dropped":[]}""");
        long before = AGENT.count("/internal/letters/triage");
        AGENT.failOn.put("/internal/letters/triage", Set.of((int) before + 7));

        JobExecution failed = window("failing");
        long firstRequests = AGENT.count("/internal/letters/triage") - before;
        int firstRows = rows();
        JobExecution restarted = window("failing");

        assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(firstRequests).isEqualTo(7);
        assertThat(firstRows).isEqualTo(5);
        assertThat(restarted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        // 25 files: 7 requests, then 20 from the sixth file on. The sixth was paid for twice.
        assertThat(AGENT.count("/internal/letters/triage") - before).isEqualTo(27);
        assertThat(rows()).isEqualTo(24);
    }

    @Test
    void aTeamThatIsNotOneOfOursFailsTheWindowAndStoresNothingOfItsChunk() throws Exception {
        AGENT.failOn.remove("/internal/letters/triage");
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"../x","customerId":null,"billId":null,"question":"","dropped":[]}""");

        JobExecution failed = window("unknown-team");

        assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(rows()).isZero();
    }
}
