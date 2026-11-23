package mobile.nimbus.assistant.byhand;

import org.springframework.stereotype.Component;

/** Three calls that end three different ways, and one switch that handles every way a call can end. */
@Component
public class Outcomes {

    private final JdkModelClient client;

    public Outcomes(JdkModelClient client) {
        this.client = client;
    }

    public String report() {
        ModelRequest reminder = this.client.request(RawModelCall.TWO_LINES, RawModelCall.BILL);
        var out = new StringBuilder();
        out.append("no cap:               ").append(describe(this.client.ask(reminder))).append('\n');
        out.append("high effort, cap 16:  ")
            .append(describe(this.client.ask(reminder.withEffort("high").withMaxOutputTokens(16))))
            .append('\n');
        out.append("cap 8:                ").append(describe(this.client.ask(reminder.withMaxOutputTokens(8))))
            .append('\n');
        return out.toString();
    }

    static String describe(Reply reply) {
        return switch (reply) {
            case Reply.Answer(String text, long in, long out) -> "ANSWER   %s (%d in, %d out)".formatted(text, in, out);
            case Reply.CutOff(String reason, long spent) ->
                "CUT OFF  %s, after %d output tokens that are still billed".formatted(reason, spent);
            case Reply.Refused(String why) -> "REFUSED  " + why;
            case Reply.Failed(int status, String message) when status == 0 -> "NO REPLY " + message;
            case Reply.Failed(int status, String message) -> "FAILED   HTTP %d: %s".formatted(status, message);
        };
    }
}
