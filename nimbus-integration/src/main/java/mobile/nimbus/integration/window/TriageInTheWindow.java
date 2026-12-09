package mobile.nimbus.integration.window;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import mobile.nimbus.integration.letters.TriageResult;
import mobile.nimbus.integration.window.BacklogReader.Letter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

/**
 * The agent as the processor of the job: one request to the agent's service for each letter. A
 * letter that is already in the table is passed over without a request, when the setting says so.
 */
public class TriageInTheWindow implements ItemProcessor<Letter, TriageResult> {

    private static final Logger log = LoggerFactory.getLogger(TriageInTheWindow.class);

    private final RestClient agent;

    private final JdbcClient jdbc;

    private final boolean passOverKnown;

    /**
     * Requests to the agent in this run of the program. A triage is one model call; when that call fails,
     * the assistant's provider client tries it once more, and this count does not see the second call.
     */
    final AtomicInteger calls = new AtomicInteger();

    public TriageInTheWindow(RestClient agent, JdbcClient jdbc, boolean passOverKnown) {
        this.agent = agent;
        this.jdbc = jdbc;
        this.passOverKnown = passOverKnown;
    }

    @Override
    public TriageResult process(Letter letter) {
        if (this.passOverKnown && this.jdbc.sql("SELECT count(*) FROM int_letter_triage WHERE letter_id = ?")
            .param(letter.letterId()).query(Integer.class).single() > 0) {
            log.info("WINDOW {} is in the table already: no request", letter.letterId());
            return null;
        }
        // Counted before it is sent: a request that fails was still paid for, and counts toward the window's limit.
        int request = this.calls.incrementAndGet();
        TriageResult triage = this.agent.post().uri("/internal/letters/triage").contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("letterId", letter.letterId(), "text", letter.text()))
            .retrieve().body(TriageResult.class);
        if (triage == null || triage.team() == null) {
            throw new IllegalStateException("The agent's service gave no team for " + letter.letterId());
        }
        // The same check as the route's: a team that is not one of ours fails the window, not the table.
        triage.known();
        log.info("WINDOW {} -> {} (request {})", letter.letterId(), triage.team(), request);
        return triage;
    }
}
