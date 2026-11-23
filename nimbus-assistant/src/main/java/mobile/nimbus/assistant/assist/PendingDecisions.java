package mobile.nimbus.assistant.assist;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

/**
 * Conversations that stopped because the model asked for something a person must allow first.
 *
 * They are kept in memory. A restart loses them, and a second instance of the service cannot
 * see them. That is good enough to learn the mechanism, and it is replaced when the assistant
 * gets a database in section 5.
 */
@Component
public class PendingDecisions {

    /**
     * @param prompt the conversation the model had seen when it asked
     * @param reply the model's reply that holds the tool calls waiting for a decision
     */
    public record Parked(Prompt prompt, ChatResponse reply, int promptTokens, int completionTokens) {
    }

    private final Map<String, Parked> parked = new ConcurrentHashMap<>();

    /** Keeps the conversation and returns the id under which a decision can be sent. */
    public String park(Parked conversation) {
        String id = UUID.randomUUID().toString();
        this.parked.put(id, conversation);
        return id;
    }

    /** Hands the conversation back once. A second decision for the same id finds nothing. */
    public Optional<Parked> take(String id) {
        return Optional.ofNullable(this.parked.remove(id));
    }
}
