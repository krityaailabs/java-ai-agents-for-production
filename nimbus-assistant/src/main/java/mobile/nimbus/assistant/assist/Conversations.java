package mobile.nimbus.assistant.assist;

import java.util.List;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionService;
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

    private final SessionService sessions;

    public Conversations(SessionService sessions) {
        this.sessions = sessions;
    }

    /** Starts a conversation and returns its id, which the screen sends back with the next question. */
    public String open() {
        Session session = this.sessions.create(CreateSessionRequest.builder().build());
        return session.id();
    }

    public boolean exists(String id) {
        return this.sessions.findById(id) != null;
    }

    /** Adds one message to the end of a conversation. */
    public void add(String id, Message message) {
        this.sessions.appendMessage(id, message);
    }

    /** Everything the model should be sent again, oldest first. */
    public List<Message> messages(String id) {
        return this.sessions.getActiveMessages(id);
    }
}
