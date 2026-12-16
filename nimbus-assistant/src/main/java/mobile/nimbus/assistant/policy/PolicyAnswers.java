package mobile.nimbus.assistant.policy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import mobile.nimbus.assistant.meter.AnswerCache;
import mobile.nimbus.assistant.meter.Routes;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PolicyIndex.How;
import mobile.nimbus.assistant.release.ProviderGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Answers a question about the company's plans, fees and rules from the policy documents:
 * first the pieces that fit the question are searched, then the model is given those pieces
 * and nothing else to answer from.
 */
@Service
public class PolicyAnswers {

    private static final Logger log = LoggerFactory.getLogger(PolicyAnswers.class);

    /** A piece the answer rests on, so that a person can open the document and check. */
    public record Source(String document, String section, String version) {
    }

    /**
     * @param found false if the documents do not hold the answer; the answer then says so
     * @param sources the pieces the model named for its answer, all of which it was given
     */
    public record Answer(String answer, boolean found, List<Source> sources) {

        public Answer {
            // A kept answer is read by many requests: none of them can change its list.
            sources = sources == null ? List.of() : List.copyOf(sources);
        }
    }

    /** What the model has to return. The provider holds it to this shape. */
    public record Reply(
            @JsonPropertyDescription("true if the sources contain the answer to the question, false if they do not") boolean found,
            @JsonPropertyDescription("the answer for the customer, or an empty text if found is false") String answer,
            @JsonPropertyDescription("the numbers of the sources the answer was taken from") List<Integer> sources) {
    }

    static final String NOT_FOUND = "I cannot find that in our policy documents. An adviser can help you with it.";

    private static final String FOR_CUSTOMERS = "You answer customers' questions about our plans, fees and rules.";

    private static final String FOR_ADVISERS = "You answer questions of our call-centre advisers about our plans, "
            + "fees and rules. Write to the adviser, about the customer. Some sources are written for advisers only. "
            + "If your answer uses one of those, end it with the sentence: From a document for advisers only.";

    private final ChatClient chatClient;

    private final PolicyIndex index;

    private final How how;

    private final int pieces;

    private final PromptFiles prompts;

    private final String prompt;

    private final boolean withoutSourceNumbers;

    private final boolean advisersNoteByCode;

    private final Routes.Route route;

    private final AnswerCache cache;

    private final String model;

    public PolicyAnswers(ChatClient.Builder builder, PolicyIndex index, PromptFiles prompts,
            @Value("${nimbus.policies.search}") String how, @Value("${nimbus.policies.pieces}") int pieces,
            @Value("${nimbus.policies.prompt}") String prompt,
            @Value("${nimbus.policies.without-source-numbers}") boolean withoutSourceNumbers,
            @Value("${nimbus.policies.advisers-note-by-code}") boolean advisersNoteByCode, Routes routes, AnswerCache cache,
            @Value("${spring.ai.openai.responses.model}") String model) {
        this.cache = cache;
        this.model = model;
        this.withoutSourceNumbers = withoutSourceNumbers;
        this.advisersNoteByCode = advisersNoteByCode;
        this.chatClient = builder.build();
        // Section 23: the route called policy may set the reasoning effort and the tier. Without it, the request is as before.
        this.route = routes.of("policy")
            .filter(route -> Routes.orNull(route.effort()) != null || Routes.orNull(route.tier()) != null)
            .orElse(null);
        this.index = index;
        this.prompts = prompts;
        this.how = How.valueOf(how.toUpperCase(Locale.ROOT));
        this.pieces = pieces;
        this.prompt = prompt;
        // A version that does not exist stops the start, not the first customer.
        prompts.text("policy-" + prompt);
    }

    public Answer answer(String question, Reader reader) {
        List<Hit> hits = pieces(question, reader);
        // Section 23: the same question, on the same pieces, asked the same way, may be answered from the cache.
        return this.cache.answer(question, reader, howAsked(), hits, () -> answer(question, hits, reader, this.prompt));
    }

    /** Section 23: what changes an answer besides the question and the pieces. All of it goes into the cache's key. */
    private String howAsked() {
        return howAsked(this.prompts.text("policy-" + this.prompt), this.model, this.route, this.withoutSourceNumbers,
                this.advisersNoteByCode);
    }

    static String howAsked(String instructions, String model, Routes.Route route, boolean withoutSourceNumbers,
            boolean advisersNoteByCode) {
        return instructions + "\nmodel " + model + ", route " + route
                + ", without source numbers " + withoutSourceNumbers + ", advisers' note by code " + advisersNoteByCode;
    }

    /** The pieces the model would be given for this question and this reader. */
    public List<Hit> pieces(String question, Reader reader) {
        return this.index.search(question, this.pieces, this.how, reader);
    }

    /**
     * The answer from pieces that have been searched already, with a chosen version of the
     * instructions. An evaluation calls this, to compare versions on the same pieces.
     */
    public Answer answer(String question, List<Hit> hits, Reader reader, String prompt) {
        if (hits.isEmpty()) {
            // Nothing in the documents is near the question. The model is not asked at all.
            log.info("POLICY no piece found for the question; the model was not called");
            return new Answer(NOT_FOUND, false, List.of());
        }
        var request = this.chatClient.prompt()
            .system(this.prompts.text("policy-" + prompt).replace("{reader}", reader == Reader.ADVISER ? FOR_ADVISERS : FOR_CUSTOMERS))
            .user(withSources(question, hits))
            // From section 24: the feature this call belongs to. While the provider is down, its calls
            // fail at once (ProviderGate), and a feature may be answered by another model.
            .advisors(advisors -> advisors.param(ProviderGate.FEATURE, reader == Reader.ADVISER ? "policy-adviser" : "policy-customer"));
        if (this.route != null) {
            request = request.options(OpenAiResponsesChatOptions.builder()
                .reasoningEffort(Routes.orNull(this.route.effort()))
                .serviceTier(Routes.orNull(this.route.tier())));
        }
        Reply reply = request.call()
            .entity(Reply.class, spec -> spec.useProviderStructuredOutput());
        if (reply == null || !reply.found() || reply.answer() == null || reply.answer().isBlank()) {
            // What the model wrote beside "not found" is for us, not for the customer.
            log.info("POLICY the model was given {} pieces and said that they do not answer the question{}", hits.size(),
                    reply == null || reply.answer() == null || reply.answer().isBlank() ? "" : ": " + reply.answer());
            return new Answer(NOT_FOUND, false, List.of());
        }
        List<Source> sources = named(reply, hits);
        if (sources.isEmpty()) {
            // An answer that names no source we gave cannot be checked by anybody. It is not passed on.
            log.info("POLICY the answer named no source that was given; it was not passed on");
            return new Answer(NOT_FOUND, false, List.of());
        }
        String answer = this.withoutSourceNumbers ? withoutSourceNumbers(reply.answer()) : reply.answer();
        if (this.advisersNoteByCode) {
            boolean internal = hits.stream()
                .anyMatch(hit -> "INTERNAL".equals(hit.audience())
                        && sources.stream().anyMatch(source -> source.document().equals(hit.document())));
            answer = withAdvisersNote(answer, internal);
        }
        return new Answer(answer, true, sources);
    }

    public static final String ADVISERS_ONLY = "From a document for advisers only.";

    /**
     * The instructions ask the model to end an answer with this note when it used a document for
     * advisers. In one live answer of thirty it wrote the note under a public rule. Which
     * documents an answer names is something the code knows, so the code decides: the note is
     * taken out wherever the model put it, and added when a named source is for advisers only.
     */
    static String withAdvisersNote(String answer, boolean internal) {
        String plain = answer.replace(ADVISERS_ONLY, "").strip();
        return internal ? plain + " " + ADVISERS_ONLY : plain;
    }

    private static final Pattern SOURCE_NUMBERS = Pattern.compile("\\s*\\[\\d+\\]");

    /**
     * The model sometimes puts the numbers of its sources into the text as well, as "[1]". They
     * belong in the field for them, and a customer has never seen a numbered source. What code
     * can take out for certain does not need a sentence in the instructions and a hope.
     */
    static String withoutSourceNumbers(String answer) {
        return SOURCE_NUMBERS.matcher(answer).replaceAll("").strip();
    }

    /** The message for the model: the pieces, numbered, and then the question. */
    public static String withSources(String question, List<Hit> hits) {
        var text = new StringBuilder("Sources:\n");
        for (int i = 0; i < hits.size(); i++) {
            Hit hit = hits.get(i);
            text.append("\n[").append(i + 1).append("] from the document \"").append(hit.title())
                .append("\", version ").append(hit.version())
                .append("INTERNAL".equals(hit.audience()) ? ", for advisers only" : "").append("\n")
                .append(hit.text()).append("\n");
        }
        return text.append("\nQuestion: ").append(question).toString();
    }

    /** The sources the model named, as far as they are numbers of pieces it was given. */
    static List<Source> named(Reply reply, List<Hit> hits) {
        var sources = new ArrayList<Source>();
        if (reply.sources() != null) {
            for (Integer number : reply.sources()) {
                if (number != null && number >= 1 && number <= hits.size()) {
                    Hit hit = hits.get(number - 1);
                    Source source = new Source(hit.document(), hit.section(), hit.version());
                    if (!sources.contains(source)) {
                        sources.add(source);
                    }
                }
            }
        }
        return sources;
    }
}
