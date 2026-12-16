package mobile.nimbus.integration.window;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobOperator;
import java.nio.file.Path;
import java.time.Duration;

import mobile.nimbus.integration.letters.TriageResult;
import mobile.nimbus.integration.window.BacklogReader.Letter;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.ChunkOrientedStepBuilder;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;

/**
 * The backlog of letters from the old mail system, sorted by the agent in a batch window: at a
 * time the operations team chooses, with a limit on what one window may spend. The result is a
 * table that the teams read, not a folder.
 *
 * A chunk is one database transaction: the reading, the agent's answers and the insert. So the
 * transaction stays open while the agent answers the letters of a chunk: chunk x the slowest answer
 * must stay well under what the database allows an open transaction.
 */
@Configuration
@Profile("window")
public class BacklogWindow {

    private static final Logger log = LoggerFactory.getLogger(BacklogWindow.class);

    @Bean
    TriageInTheWindow triageInTheWindow(@Value("${nimbus.letters.assistant}") String assistant, JdbcClient jdbc,
            @Value("${nimbus.window.repeated-letters}") String repeated, @Value("${nimbus.window.agent-timeout}") Duration timeout) {
        var http = new SimpleClientHttpRequestFactory();
        http.setConnectTimeout(Duration.ofSeconds(5));
        http.setReadTimeout(timeout);
        RestClient agent = RestClient.builder().baseUrl("http://" + assistant).requestFactory(http).build();
        return new TriageInTheWindow(agent, jdbc, "pass-over".equals(repeated));
    }

    @Bean
    Step triage(JobRepository jobs, PlatformTransactionManager transactions, JdbcClient jdbc, TriageInTheWindow agent,
            @Value("${nimbus.window.backlog}") Path backlog, @Value("${nimbus.window.chunk}") int chunk,
            @Value("${nimbus.window.max-model-calls}") int budget, @Value("${nimbus.window.max-time}") Duration maxTime,
            @Value("${nimbus.window.repeated-letters}") String repeated) {
        BacklogReader reader = new BacklogReader(backlog);
        ChunkOrientedStepBuilder<Letter, TriageResult> step = new StepBuilder("triage", jobs).<Letter, TriageResult>chunk(chunk)
            .transactionManager(transactions)
            .reader(reader)
            .processor(agent)
            .writer(writer(jdbc, repeated))
            .listener(new ModelCallBudget(agent.calls, budget, maxTime, reader));
        return switch (repeated) {
            // A letter that is in the table already makes the insert fail. The chunk is rolled back,
            // and the step goes through it again one letter at a time, to find the one to skip.
            case "skip" -> step.faultTolerant().skip(DuplicateKeyException.class).skipLimit(10).build();
            // The same, and the step keeps what the processor returned, so it does not ask again.
            case "skip-keep" -> step.faultTolerant().skip(DuplicateKeyException.class).skipLimit(10).processorNonTransactional().build();
            // A letter that is in the table already is passed over before the agent is asked.
            case "pass-over" -> step.build();
            default -> throw new IllegalArgumentException("nimbus.window.repeated-letters is skip, skip-keep or pass-over, not " + repeated);
        };
    }

    @Bean
    Job backlog(JobRepository jobs, Step triage) {
        return new JobBuilder("backlog", jobs).start(triage).build();
    }

    /**
     * A window whose program was killed leaves its execution STARTED in the job repository, and the
     * next start with the same parameters is refused. With nimbus.window.recover=true, and only when
     * you know that program is gone, such an execution is marked as failed first, and this start goes
     * on after its last written chunk.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    ApplicationRunner recoverAWindowWhoseProgramIsGone(JobRepository jobs, JobOperator operator,
            @Value("${nimbus.window.recover}") boolean recover) {
        return arguments -> {
            if (!recover) {
                return;
            }
            for (JobExecution gone : jobs.findRunningJobExecutions("backlog")) {
                // The status before: recover changes the execution that was passed in, and it would be read twice as the new one.
                BatchStatus was = gone.getStatus();
                JobExecution recovered = operator.recover(gone);
                log.info("WINDOW execution {} was {}, its program is gone: now {}", gone.getId(), was, recovered.getStatus());
            }
        };
    }

    private static ItemWriter<TriageResult> writer(JdbcClient jdbc, String repeated) {
        // With pass-over, a letter twice in one chunk still reaches the insert twice: the second one changes nothing.
        String insert = "INSERT INTO int_letter_triage (letter_id, team, customer_id, bill_id, question) VALUES (?, ?, ?, ?, ?)"
                + ("pass-over".equals(repeated) ? " ON CONFLICT (letter_id) DO NOTHING" : "");
        return items -> {
            for (TriageResult t : items) {
                jdbc.sql(insert).params(t.letterId(), t.team(), t.customerId(), t.billId(), t.question()).update();
            }
        };
    }
}
