package mobile.nimbus.assistant.desk;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import mobile.nimbus.assistant.BillingClient.LatestBill;
import mobile.nimbus.assistant.desk.BillRiseExplainer.Explained;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Service;

/**
 * A router: one model call reads the adviser's question and names the kind of question it is.
 * Everything after that is ordinary code, a different fixed path for each kind. The model
 * chooses the path. It does not walk it.
 */
@Service
public class Desk {

    private static final Logger log = LoggerFactory.getLogger(Desk.class);

    /** The kinds of question this desk has a fixed path for, and one for everything else. */
    public enum Route {

        BILL_RISE, PAYMENT_STATUS, OTHER

    }

    /** What the sorting call returns. The provider holds the model to this shape. */
    public record Sorted(
            @JsonPropertyDescription("BILL_RISE, PAYMENT_STATUS or OTHER, as defined in the instructions") Route route) {
    }

    static final String SORTING = """
            You sort one question from a call-centre adviser about the bills of the customer on the line. \
            Name exactly one kind.
            BILL_RISE: the question asks why the newest bill is higher or lower than the bill before it, \
            or why the customer is paying more or less than last time, and asks nothing else.
            PAYMENT_STATUS: the question asks whether the newest bill has been paid, and asks nothing else.
            OTHER: every other question. That includes questions that ask for two things, \
            questions about other bills or other customers, statements, and requests to change anything.""";

    static final String CANNOT_HELP = "This desk can explain why the newest bill is higher or lower, and say whether it "
            + "is paid. It has no fixed answer for this question.";

    /**
     * @param handledBy which path produced the answer
     * @param modelCalls how many model calls this one question took
     */
    public record DeskAnswer(String answer, Route route, String handledBy, int modelCalls, int promptTokens,
            int completionTokens) {
    }

    private final ChatClient sorter;

    private final BillingClient billing;

    private final BillRiseExplainer explainer;

    public Desk(ChatClient.Builder builder, BillingClient billing, BillRiseExplainer explainer) {
        this.sorter = builder.defaultSystem(SORTING).build();
        this.billing = billing;
        this.explainer = explainer;
    }

    public DeskAnswer answer(int customerId, String question) {
        // The one decision the model makes: which path. No tools are offered, and no bill is in the prompt.
        var sorted = this.sorter.prompt()
            .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
            .user(question)
            .call()
            .responseEntity(Sorted.class, spec -> spec.useProviderStructuredOutput());
        Route route = Optional.ofNullable(sorted.entity()).map(Sorted::route).orElse(Route.OTHER);
        Usage sorting = usage(sorted.response());
        log.info("DESK route {} for: {}", route, question);
        return switch (route) {
            case BILL_RISE -> billRise(customerId, sorting);
            case PAYMENT_STATUS -> paymentStatus(customerId, sorting);
            case OTHER -> new DeskAnswer(CANNOT_HELP, Route.OTHER, "nobody", 1, sorting.getPromptTokens(),
                    sorting.getCompletionTokens());
        };
    }

    /** The chain of the last lecture, reached through the router. */
    private DeskAnswer billRise(int customerId, Usage sorting) {
        List<Bill> bills = this.billing.lastBills(customerId, 2);
        if (bills.size() < 2) {
            return new DeskAnswer("This customer does not have two bills to compare.", Route.BILL_RISE, "code", 1,
                    sorting.getPromptTokens(), sorting.getCompletionTokens());
        }
        Explained explained = this.explainer.explain(BillRise.between(bills.get(0), bills.get(1)));
        return new DeskAnswer(explained.answer(), Route.BILL_RISE, "chain, worded by " + explained.writtenBy(),
                1 + explained.modelCalls(), sorting.getPromptTokens() + explained.promptTokens(),
                sorting.getCompletionTokens() + explained.completionTokens());
    }

    /** No second model call at all: the answer is a fact from billing in a fixed sentence. */
    private DeskAnswer paymentStatus(int customerId, Usage sorting) {
        String answer = this.billing.latestBill(customerId)
            .map(Desk::statusSentence)
            .orElse("This customer has no bills.");
        return new DeskAnswer(answer, Route.PAYMENT_STATUS, "code", 1, sorting.getPromptTokens(),
                sorting.getCompletionTokens());
    }

    private static String statusSentence(LatestBill bill) {
        return "The newest bill, %d for %s, is %s. The amount is %s, due on %s.".formatted(bill.billId(),
                bill.period(), bill.status().toLowerCase(Locale.ROOT),
                BillRise.rupees(new BigDecimal(bill.amountDue())), bill.dueDate());
    }

    private static Usage usage(ChatResponse response) {
        return response.getMetadata().getUsage();
    }
}
