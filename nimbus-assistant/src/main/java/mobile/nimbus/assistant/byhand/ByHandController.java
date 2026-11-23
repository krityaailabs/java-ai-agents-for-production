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

    public ByHandController(RawModelCall raw) {
        this.raw = raw;
    }

    /** The provider's answer exactly as it arrived. lines=2 sends the instructions as a two-line text block. */
    @GetMapping("/raw")
    public String raw(@RequestParam(defaultValue = "1") int lines) throws IOException, InterruptedException {
        String instructions = lines == 2 ? RawModelCall.TWO_LINES : RawModelCall.ONE_LINE;
        HttpResponse<String> response = this.raw.send(instructions, RawModelCall.BILL);
        return "HTTP " + response.statusCode() + "\n\n" + response.body() + "\n";
    }
}
