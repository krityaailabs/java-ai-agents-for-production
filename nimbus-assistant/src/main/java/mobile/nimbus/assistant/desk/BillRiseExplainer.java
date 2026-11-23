package mobile.nimbus.assistant.desk;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import mobile.nimbus.assistant.desk.BillRise.Change;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Service;

/**
 * A chain: a fixed row of steps, in an order that our code decides. The model is one of the
 * steps. It gets figures that Java has already worked out, and its only job is the wording.
 */
@Service
public class BillRiseExplainer {

    private static final Logger log = LoggerFactory.getLogger(BillRiseExplainer.class);

    static final String SYSTEM = """
            You help a call-centre adviser explain a bill to a customer on the phone. \
            You are given a comparison of two bills that has already been worked out. \
            Say it in two or three plain, friendly sentences that can be read aloud. \
            Use only the figures you are given, write amounts with the rupee sign, and do no arithmetic of your own. \
            No markdown.""";

    /**
     * @param writtenBy "model", or "template" when the model's text was not used
     * @param doubts why the model's text was not used; empty when it was
     */
    public record Explained(String answer, String writtenBy, BillRise rise, int modelCalls, int promptTokens,
            int completionTokens, List<String> doubts) {
    }

    private static final Pattern RUPEES = Pattern.compile("₹\\s?([0-9]+(?:,[0-9]+)*(?:\\.[0-9]+)?)");

    private final ChatClient chatClient;

    public BillRiseExplainer(ChatClient.Builder builder) {
        this.chatClient = builder.defaultSystem(SYSTEM).build();
    }

    public Explained explain(BillRise rise) {
        try {
            // Step 3 of the chain, and the only one that is a model call. No tools are offered.
            ChatResponse reply = this.chatClient.prompt()
                .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
                .user(rise.inWords())
                .call()
                .chatResponse();
            String text = reply.getResult().getOutput().getText();
            Usage usage = reply.getMetadata().getUsage();
            // Step 4: the model was told to use only our figures. This checks that it did.
            List<String> doubts = doubts(rise, text);
            if (!doubts.isEmpty()) {
                log.warn("CHAIN the model's wording is not used: {}", doubts);
                return new Explained(rise.inWords(), "template", rise, 1, usage.getPromptTokens(),
                        usage.getCompletionTokens(), doubts);
            }
            return new Explained(text, "model", rise, 1, usage.getPromptTokens(), usage.getCompletionTokens(),
                    List.of());
        }
        catch (RuntimeException failed) {
            // A failed call, an empty reply, a text that cannot be read: the adviser still gets the figures.
            log.warn("CHAIN the wording step failed, the template is used: {}", failed.toString());
            return new Explained(rise.inWords(), "template", rise, 1, 0, 0, List.of("The wording step failed."));
        }
    }

    /** One sentence for every rupee amount in the text that is not a figure of the comparison. */
    static List<String> doubts(BillRise rise, String text) {
        var known = new ArrayList<BigDecimal>(List.of(rise.previousTotal(), rise.newestTotal(), rise.difference().abs()));
        for (Change change : rise.changes()) {
            if (change.before() != null) {
                known.add(change.before());
            }
            if (change.after() != null) {
                known.add(change.after());
            }
            known.add(change.difference().abs());
        }
        var doubts = new ArrayList<String>();
        if (text == null || text.isBlank()) {
            doubts.add("The text is empty.");
            return doubts;
        }
        Matcher amounts = RUPEES.matcher(text);
        while (amounts.find()) {
            var amount = new BigDecimal(amounts.group(1).replace(",", ""));
            if (known.stream().noneMatch(figure -> figure.compareTo(amount) == 0)) {
                doubts.add("The text has %s, which is not a figure of the comparison.".formatted(amounts.group()));
            }
        }
        if (!amounts.reset().find()) {
            doubts.add("The text has no amounts at all.");
        }
        return doubts;
    }
}
