package mobile.nimbus.assistant.credit;

import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A model that a test plays: it gives the replies it was handed, in order, and remembers what it
 * was sent. With it, the whole flow of a credit can be tried without a recording.
 */
final class Played {

    static final JsonMapper JSON = JsonMapper.builder().build();

    /** The arguments with which the played model proposes. The contract of the tools server has an example for them. */
    static final String ROAMING = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399.0,"
            + "\"reason\":\"The customer did not travel and did not use the roaming pack.\"}";

    /** The same charge, in part. */
    static final String PART = "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":100.0,"
            + "\"reason\":\"The customer used the roaming pack for two days of seven.\"}";

    final Deque<Reply> replies = new ConcurrentLinkedDeque<>();

    /** The conversation of every model call, as it was sent. */
    final List<List<JsonNode>> sent = new CopyOnWriteArrayList<>();

    final Model model = (instructions, conversation, tools, timeout) -> {
        this.sent.add(List.copyOf(conversation));
        return this.replies.removeFirst();
    };

    static Reply asks(String callId, String tool, String arguments) {
        JsonNode call = JSON.createObjectNode().put("type", "function_call").put("call_id", callId).put("name", tool)
            .put("arguments", arguments);
        return new Reply(200, List.of(call), new Usage(600, 30), null);
    }

    static Reply words(String text) {
        JsonNode message = JSON.readTree("{\"type\":\"message\",\"content\":[{\"text\":" + JSON.writeValueAsString(text) + "}]}");
        return new Reply(200, List.of(message), new Usage(700, 25), null);
    }

    static Reply fails() {
        return new Reply(400, List.of(), new Usage(0, 0), "the provider rejected the request");
    }

    /** The two replies with which a run reaches its proposal: look at the newest bill, then propose. */
    void looksAndProposes(String arguments) {
        this.replies.add(asks("call_1", "recentBills", "{\"count\":1}"));
        this.replies.add(asks("call_2", "proposeCredit", arguments));
    }

    /** What the model was told about the decision: the last item of the conversation it was sent last. */
    JsonNode toldLast() {
        JsonNode last = this.sent.getLast().getLast();
        return JSON.readTree(last.path("output").asString());
    }

}
