package mobile.nimbus.assistant.summary;

import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/** Summarises a customer's last three bills for the adviser who has the customer on the line. */
@Service
public class BillSummaryService {

    private static final Logger log = LoggerFactory.getLogger(BillSummaryService.class);

    static final String SYSTEM = """
            You help Nimbus Mobile call-centre advisers. An adviser has a customer on the line \
            and ten seconds to read. Use only the bills you are given. Amounts are in Indian rupees.""";

    static final String REQUEST = """
            Here are the customer's last {count} bills, oldest first.

            {bills}
            Summarise them for the adviser: what changed, what is owed, and anything unusual.""";

    private final BillingClient billing;

    private final ChatClient chatClient;

    private final SummaryProperties properties;

    public BillSummaryService(BillingClient billing, ChatClient.Builder builder, SummaryProperties properties) {
        this.billing = billing;
        this.chatClient = builder.defaultSystem(SYSTEM).build();
        this.properties = properties;
    }

    /** The first attempt: whatever text the model writes. */
    public String summarise(int customerId) {
        List<Bill> bills = this.billing.lastBills(customerId, 3);
        if (bills.isEmpty()) {
            return "No bills found for customer " + customerId + ".";
        }
        return about(bills).call().content();
    }

    /** The bills, what is outstanding, and the model's summary. Empty when the customer has no bills. */
    public Optional<BillSummaryView> summary(int customerId) {
        List<Bill> bills = this.billing.lastBills(customerId, 3);
        if (bills.isEmpty()) {
            return Optional.empty();
        }
        try {
            // The provider enforces the schema itself, instead of reading it as text in the prompt.
            BillSummary summary = about(bills).call().entity(BillSummary.class, spec -> {
                spec.useProviderStructuredOutput();
                if (this.properties.validateSchema()) {
                    spec.validateSchema();
                }
            });
            return Optional.of(BillSummaryView.of(customerId, bills, summary));
        }
        catch (RuntimeException ex) {
            // Whatever went wrong with the model, the adviser still gets the bills.
            log.warn("No summary for customer {}: {}", customerId, describe(ex));
            return Optional.of(BillSummaryView.withoutSummary(customerId, bills, describe(ex)));
        }
    }

    /**
     * The summary as plain text, handed over piece by piece while the model is still writing.
     * Nothing checks this text against the bills: by the time it is complete, the adviser has read it.
     */
    public Flux<String> spoken(int customerId) {
        List<Bill> bills = this.billing.lastBills(customerId, 3);
        if (bills.isEmpty()) {
            return Flux.just("No bills found for customer " + customerId + ".");
        }
        return this.chatClient.prompt()
            .options(options())
            .user(user -> user.text(REQUEST + " Reply in two plain sentences, with no markdown.")
                .param("count", bills.size())
                .param("bills", BillText.of(bills)))
            .stream()
            .content();
    }

    private ChatClient.ChatClientRequestSpec about(List<Bill> bills) {
        return this.chatClient.prompt()
            .options(options())
            .user(user -> user.text(REQUEST).param("count", bills.size()).param("bills", BillText.of(bills)));
    }

    private OpenAiResponsesChatOptions.Builder options() {
        var options = OpenAiResponsesChatOptions.builder().reasoningEffort("low");
        if (this.properties.maxOutputTokens() != null) {
            options.maxOutputTokens(this.properties.maxOutputTokens());
        }
        if (this.properties.timeout() != null) {
            options.timeout(this.properties.timeout());
        }
        return options;
    }

    /**
     * The exception's class and the first line of its message, and the same for its cause. The
     * cause is where a timeout says that it was a timeout.
     */
    private static String describe(Throwable ex) {
        String message = String.valueOf(ex.getMessage()).lines().findFirst().orElse("");
        String line = ex.getClass().getSimpleName() + ": " + message;
        return ex.getCause() == null ? line : line + " <- " + describe(ex.getCause());
    }
}
