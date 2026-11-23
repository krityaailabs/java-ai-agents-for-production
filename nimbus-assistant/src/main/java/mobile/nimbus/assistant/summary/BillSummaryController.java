package mobile.nimbus.assistant.summary;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/** What the call-centre screen calls when an adviser opens a customer. */
@RestController
public class BillSummaryController {

    private final BillSummaryService summaries;

    public BillSummaryController(BillSummaryService summaries) {
        this.summaries = summaries;
    }

    @GetMapping(path = "/customers/{customerId}/bill-summary/text", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    public String text(@PathVariable int customerId) {
        return this.summaries.summarise(customerId);
    }

    @GetMapping("/customers/{customerId}/bill-summary")
    public ResponseEntity<BillSummaryView> summary(@PathVariable int customerId) {
        return ResponseEntity.of(this.summaries.summary(customerId));
    }

    /** Server-sent events: one event for each piece of text, as the model produces it. */
    @GetMapping(path = "/customers/{customerId}/bill-summary/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> stream(@PathVariable int customerId) {
        return this.summaries.spoken(customerId);
    }
}
