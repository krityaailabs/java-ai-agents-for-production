package mobile.nimbus.integration.window;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import mobile.nimbus.integration.letters.StubAgent;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A window whose program was killed leaves its execution running in the job repository: the next
 * start is refused, until the execution is recovered.
 */
@Testcontainers
@ActiveProfiles("window")
@DirtiesContext
@SpringBootTest(properties = { "spring.batch.job.enabled=false", "nimbus.window.max-model-calls=0", "nimbus.window.recover=true" })
class WindowRecoverTest {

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
    JobRepository jobs;

    @Autowired
    Job backlog;

    @Autowired
    ApplicationRunner recoverAWindowWhoseProgramIsGone;

    @Test
    void aWindowLeftRunningIsRefusedUntilItIsRecovered() throws Exception {
        AGENT.answers.put("/internal/letters/triage", """
                {"letterId":"$letterId","team":"general","customerId":null,"billId":null,"question":"","dropped":[]}""");
        JobParameters killed = new JobParametersBuilder().addString("window", "killed").toJobParameters();
        // What a program that was killed in the middle of a window leaves behind.
        JobExecution left = this.jobs.createJobExecution(this.jobs.createJobInstance("backlog", killed), killed, new ExecutionContext());
        left.setStatus(BatchStatus.STARTED);
        this.jobs.update(left);

        assertThatThrownBy(() -> this.operator.start(this.backlog, killed)).isInstanceOf(JobExecutionAlreadyRunningException.class);

        // What it logs is kept in a list: the tests print no INFO lines.
        Logger log = (Logger) LoggerFactory.getLogger(BacklogWindow.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        log.setAdditive(false);
        log.setLevel(Level.INFO);
        try {
            this.recoverAWindowWhoseProgramIsGone.run(new DefaultApplicationArguments());
        }
        finally {
            log.detachAppender(lines);
            log.setAdditive(true);
            log.setLevel(null);
        }
        assertThat(lines.list).extracting(ILoggingEvent::getFormattedMessage)
            .anyMatch(line -> line.endsWith("was STARTED, its program is gone: now FAILED"));
        JobExecution again = this.operator.start(this.backlog, killed);

        assertThat(again.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    }
}
