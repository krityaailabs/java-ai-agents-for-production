package mobile.nimbus.assistant.byhand;

import java.io.IOException;
import java.net.http.HttpResponse;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Section 2: model calls written by hand. Try: curl -s localhost:8080/byhand/raw */
@RestController
@RequestMapping(path = "/byhand", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
public class ByHandController {

    private final RawModelCall raw;

    private final JdkModelClient client;

    private final Outcomes outcomes;

    private final RemindersReport reminders;

    public ByHandController(RawModelCall raw, JdkModelClient client, Outcomes outcomes, RemindersReport reminders) {
        this.raw = raw;
        this.client = client;
        this.outcomes = outcomes;
        this.reminders = reminders;
    }

    /** The provider's answer exactly as it arrived. lines=2 sends the instructions as a two-line text block. */
    @GetMapping("/raw")
    public String raw(@RequestParam(defaultValue = "1") int lines) throws IOException, InterruptedException {
        String instructions = lines == 2 ? RawModelCall.TWO_LINES : RawModelCall.ONE_LINE;
        HttpResponse<String> response = this.raw.send(instructions, RawModelCall.BILL);
        return "HTTP " + response.statusCode() + "\n\n" + response.body() + "\n";
    }

    /** The same call with records. The two-line instructions that broke the raw call are the default here. */
    @GetMapping("/typed")
    public String typed(@RequestParam(defaultValue = "2") int lines, @RequestParam(defaultValue = "low") String effort)
            throws IOException, InterruptedException {
        String instructions = lines == 2 ? RawModelCall.TWO_LINES : RawModelCall.ONE_LINE;
        ModelResponse response = this.client.send(this.client.request(instructions, RawModelCall.BILL).withEffort(effort));
        var out = new StringBuilder();
        out.append("status:        %s\n".formatted(response.status()));
        out.append("output items:  %s\n".formatted(response.output().stream().map(ModelResponse.Item::type).toList()));
        out.append("text:          %s\n".formatted(response.text()));
        out.append("usage:         %s\n".formatted(response.usage()));
        out.append("error:         %s\n".formatted(response.error()));
        return out.toString();
    }

    /** Three calls that end three different ways. */
    @GetMapping("/outcomes")
    public String outcomes() {
        return this.outcomes.report();
    }

    /** A reminder for every overdue bill. how is sequential, pool, virtual or bounded. */
    @GetMapping("/reminders")
    public String reminders(@RequestParam(defaultValue = "sequential") String how,
            @RequestParam(defaultValue = "jdk") String client, @RequestParam(defaultValue = "4") int limit,
            @RequestParam(defaultValue = "60000") long deadlineMs) {
        return this.reminders.run(how, client, limit, deadlineMs);
    }
}
