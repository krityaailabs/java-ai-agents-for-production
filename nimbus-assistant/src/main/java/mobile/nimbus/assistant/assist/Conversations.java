package mobile.nimbus.assistant.assist;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.compaction.CompactionResult;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What has been said in each conversation so far. The model keeps nothing between two calls,
 * so whatever it should "remember" has to be sent to it again, and this is where we keep it.
 *
 * A conversation is one session of the framework's session memory. Its messages are rows in
 * the database, so a restart loses nothing and every instance of the service sees the same.
 */
@Component
public class Conversations {

    private static final Logger log = LoggerFactory.getLogger(Conversations.class);

    private final SessionService sessions;

    private final int keepTurns;

    public Conversations(SessionService sessions, @Value("${nimbus.assist.memory.keep-turns:0}") int keepTurns) {
        this.sessions = sessions;
        this.keepTurns = keepTurns;
    }

    /**
     * Starts a conversation about one customer and returns its id, which the screen sends back
     * with the next question. The customer is written into the session and never changes.
     */
    public String open(int customerId) {
        Session session = this.sessions.create(CreateSessionRequest.builder()
            .metadata(SessionAttributes.PRINCIPAL_NAME, String.valueOf(customerId))
            .build());
        return session.id();
    }

    /**
     * True only if the conversation exists and is about this customer. A conversation about
     * somebody else is treated exactly like one that does not exist.
     */
    public boolean belongsTo(String id, int customerId) {
        Session session = this.sessions.findById(id);
        return session != null && String.valueOf(customerId).equals(SessionAttributes.principalName(session));
    }

    /** Adds one message to the end of a conversation. */
    public void add(String id, Message message) {
        this.sessions.appendMessage(id, message);
    }

    /**
     * Called when a question has been answered. If the conversation has grown past the limit,
     * only its newest turns stay in what the model is sent. A turn is one question with everything
     * that answered it. Nothing is deleted: the older rows stay in the database.
     */
    public void turnEnded(String id) {
        if (this.keepTurns <= 0) {
            return;
        }
        CompactionResult result = this.sessions.compact(id, new TurnCountTrigger(this.keepTurns),
                WindowCompactionStrategy.builder().lastTurns(this.keepTurns).build());
        if (!result.isUnchanged()) {
            log.info("MEMORY {} messages left the model's view, about {} tokens", result.coveredEventCount(),
                    result.tokensEstimatedSaved());
        }
    }

    /** Everything the model should be sent again, oldest first. */
    public List<Message> messages(String id) {
        return this.sessions.getActiveMessages(id);
    }
}
