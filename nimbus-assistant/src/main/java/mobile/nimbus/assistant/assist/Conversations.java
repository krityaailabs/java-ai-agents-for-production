package mobile.nimbus.assistant.assist;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.ai.chat.messages.Message;
import org.springframework.stereotype.Component;

/**
 * What has been said in each conversation so far. The model keeps nothing between two calls,
 * so whatever it should "remember" has to be sent to it again, and this is where we keep it.
 *
 * This first version is a map in memory. A restart empties it.
 */
@Component
public class Conversations {

    private final Map<String, List<Message>> messages = new ConcurrentHashMap<>();

    /** Starts a conversation and returns its id, which the screen sends back with the next question. */
    public String open() {
        String id = UUID.randomUUID().toString();
        this.messages.put(id, new CopyOnWriteArrayList<>());
        return id;
    }

    public boolean exists(String id) {
        return this.messages.containsKey(id);
    }

    /** Adds one message to the end of a conversation. */
    public void add(String id, Message message) {
        this.messages.get(id).add(message);
    }

    /** Everything said so far, oldest first. */
    public List<Message> messages(String id) {
        return List.copyOf(this.messages.get(id));
    }
}
