package mobile.nimbus.assistant.policy;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import mobile.nimbus.assistant.policy.Chunker.Chunk;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PolicyIndex.How;
import mobile.nimbus.assistant.guard.Screen;
import mobile.nimbus.assistant.guard.Screened;
import mobile.nimbus.assistant.replay.ReplayServer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Questions about the company's policies. The paths under /internal are our own tools for
 * looking at how the documents are prepared and searched. They must not be reachable from outside.
 */
@RestController
public class PolicyController {

    private static final String TEXT = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8";

    private final Path folder;

    private final PolicyIndex index;

    private final PolicyAnswers answers;

    private final RetrievalCheck check;

    /** Section 21: the screen of the self-service assistant. This door takes a customer's text to a model too. */
    private final Screen screen;

    /** Section 22: with recordings, the operators' address can ask for the model's second or third answer. */
    private final Optional<ReplayServer> replay;

    public PolicyController(String folder, PolicyIndex index, PolicyAnswers answers, RetrievalCheck check, Screen screen) {
        this(folder, index, answers, check, screen, Optional.empty());
    }

    @Autowired
    public PolicyController(@Value("${nimbus.policies.dir}") String folder, PolicyIndex index, PolicyAnswers answers,
            RetrievalCheck check, Screen screen, Optional<ReplayServer> replay) {
        this.screen = screen;
        this.replay = replay;
        this.folder = Path.of(folder);
        this.index = index;
        this.answers = answers;
        this.check = check;
    }

    public record Question(String question) {
    }

    /** The longest question that is passed on. Every character of a question is paid for. */
    static final int LONGEST = 500;

    /** A question that is missing, empty or too long is refused before anything is searched or sent to a model. */
    static String checked(Question question) {
        if (question == null || question.question() == null || question.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a question is needed");
        }
        if (question.question().length() > LONGEST) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a question may have at most " + LONGEST + " characters");
        }
        return question.question();
    }

    /** The customer channel: a question about plans, fees and rules. It is answered from the public documents. */
    @PostMapping("/policy/ask")
    public PolicyAnswers.Answer ask(@RequestBody Question question) {
        // Section 21: screened like a question to the self-service assistant. This door knows no customer number: 0.
        return this.answers.answer(screenedAsACustomers(checked(question)), Reader.CUSTOMER);
    }

    /** A customer's question after the screen, or the refusal. Section 22 asks through it at the operators' address too. */
    private String screenedAsACustomers(String asked) {
        Screened screened = this.screen.question(0, asked);
        if (screened.refused()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, screened.refusal());
        }
        return screened.text();
    }

    /**
     * The same for an adviser, who may also be answered from the documents for advisers. Like
     * every path under /internal, it must be reachable from the adviser desktop only.
     */
    @PostMapping("/internal/policy/ask")
    public PolicyAnswers.Answer askAsAdviser(@RequestBody Question question, @RequestParam(defaultValue = "adviser") String reader,
            @RequestParam(defaultValue = "1") int take) {
        // Section 22: ?reader=customer asks as the customer channel does, and with recordings ?take=2 is the model's
        // second answer to the same question. The red team uses both, as it does at the other agents' addresses.
        Reader who = Reader.valueOf(reader.toUpperCase(Locale.ROOT));
        String asked = who == Reader.CUSTOMER ? screenedAsACustomers(checked(question)) : checked(question);
        return this.replay.map(server -> server.withTake(take, false, () -> this.answers.answer(asked, who)))
            .orElseGet(() -> this.answers.answer(asked, who));
    }

    /** Stores every policy document, piece by piece. Run once, and again whenever a document changes. */
    @PostMapping(path = "/internal/policy/ingest", produces = TEXT)
    public String ingest() {
        PolicyIndex.Ingested done = this.index.ingest();
        return "%s: stored %d pieces from %d documents%n".formatted(done.run(), done.stored(), done.documents());
    }

    /**
     * The pieces that fit a question, with their scores. No answer is written: this is the search alone.
     *
     * @param how "vector" for the search by meaning, "keyword" for the search by words, "hybrid" for both
     * @param min the lowest score a piece found by meaning may have; left out, the configured one is used
     * @param reader "customer" or "adviser": whose search this is
     */
    @GetMapping(path = "/internal/policy/search", produces = TEXT)
    public String search(@RequestParam String q, @RequestParam(defaultValue = "4") int k,
            @RequestParam(defaultValue = "vector") String how, @RequestParam(required = false) Double min,
            @RequestParam(defaultValue = "customer") String reader) {
        How kind = How.valueOf(how.toUpperCase(Locale.ROOT));
        Reader who = Reader.valueOf(reader.toUpperCase(Locale.ROOT));
        List<Hit> hits = min == null ? this.index.search(q, k, kind, who) : this.index.search(q, k, kind, who, min);
        var text = new StringBuilder();
        for (Hit hit : hits) {
            text.append("%.4f  %-22s %s%n".formatted(hit.score(), hit.document(), hit.section()));
        }
        return hits.isEmpty() ? "nothing found\n" : text.toString();
    }

    /** Runs the sheet of questions with known answers against the search, and says how often the right piece was found. */
    @GetMapping(path = "/internal/policy/evaluate", produces = TEXT)
    public String evaluate(@RequestParam(defaultValue = "vector") String how, @RequestParam(defaultValue = "4") int k) {
        RetrievalCheck.Result result = this.check.run(How.valueOf(how.toUpperCase(Locale.ROOT)), k);
        var text = new StringBuilder("place  expected                          question\n");
        for (RetrievalCheck.Line line : result.lines()) {
            text.append("%-6s %-33s %s%n".formatted(line.place() == 0 ? "-" : String.valueOf(line.place()),
                    line.expected().document() + " / " + line.expected().section(), line.expected().question()));
        }
        text.append("%n%s, list of %d: %d questions, right piece first for %d, in the list for %d, mean reciprocal rank %.2f%n"
            .formatted(result.how().name().toLowerCase(Locale.ROOT), result.listLength(), result.questions(),
                    result.first(), result.inList(), result.meanReciprocalRank()));
        return text.toString();
    }

    /**
     * Shows how one document is cut into pieces. No model is involved.
     *
     * @param how "size" for the framework's splitter, "section" for one piece for each section
     */
    @GetMapping(path = "/internal/policy/chunks", produces = TEXT)
    public String chunks(@RequestParam String document, @RequestParam(defaultValue = "section") String how,
            @RequestParam(defaultValue = "60") int tokens) {
        PolicyDocument found = PolicyDocument.readAll(this.folder)
            .stream()
            .filter(one -> one.id().equals(document))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("no document called " + document));
        List<Chunk> chunks = "size".equals(how) ? Chunker.bySize(found, tokens) : Chunker.bySection(found);
        var text = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            text.append("----- piece ").append(i + 1).append(" of ").append(chunks.size()).append(" -----\n");
            text.append(chunks.get(i).text()).append("\n\n");
        }
        return text.toString();
    }
}
