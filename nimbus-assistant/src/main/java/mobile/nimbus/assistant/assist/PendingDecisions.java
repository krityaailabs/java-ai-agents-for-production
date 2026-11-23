package mobile.nimbus.assistant.assist;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

/**
 * Conversations that stopped because the model asked for something a person must allow first,
 * and what became of each one.
 *
 * They are kept in memory. A restart loses them, and a second instance of the service cannot
 * see them. That is good enough to learn the mechanism, and it is replaced when the assistant
 * gets a database in section 5.
 */
@Component
public class PendingDecisions {

    /**
     * @param conversation the id of the conversation this belongs to
     * @param prompt everything the model had seen when it asked
     * @param reply the model's reply that holds the tool calls waiting for a decision
     */
    public record Parked(String conversation, Prompt prompt, ChatResponse reply, int promptTokens,
            int completionTokens) {
    }

    private final Map<String, Parked> parked = new ConcurrentHashMap<>();

    /**
     * What became of every id that has been decided, or is being decided right now. Each entry
     * is a promise of an outcome: it is put in before the work starts and filled in when it ends.
     */
    private final Map<String, CompletableFuture<Optional<Object>>> outcomes = new ConcurrentHashMap<>();

    /** Keeps the conversation and returns the id under which a decision can be sent. */
    public String park(Parked conversation) {
        String id = UUID.randomUUID().toString();
        this.parked.put(id, conversation);
        return id;
    }

    /**
     * Carries out a decision once. The first request for an id runs the work. Every later request
     * for the same id, and any that arrives while the first is still running, waits for that
     * outcome and runs nothing. If the work throws, nothing is kept and the id can be tried again.
     * Whatever happens, the promise is settled, so that nobody is left waiting on it.
     *
     * @return empty when the id was never issued
     */
    @SuppressWarnings("unchecked") // an id is always decided with the same kind of outcome
    public <T> Optional<T> decideOnce(String id, Function<Parked, T> work) {
        var mine = new CompletableFuture<Optional<Object>>();
        // The promise goes in before the conversation is looked at, so nobody can slip in between.
        CompletableFuture<Optional<Object>> earlier = this.outcomes.putIfAbsent(id, mine);
        if (earlier != null) {
            return (Optional<T>) earlier.join();
        }
        try {
            Parked conversation = this.parked.get(id);
            if (conversation == null) {
                this.outcomes.remove(id, mine);
                mine.complete(Optional.empty());
                return Optional.empty();
            }
            T outcome = work.apply(conversation);
            mine.complete(Optional.of(outcome));
            this.parked.remove(id);
            return Optional.of(outcome);
        }
        catch (Throwable failed) {
            this.outcomes.remove(id, mine);
            mine.completeExceptionally(failed);
            throw failed;
        }
    }
}
