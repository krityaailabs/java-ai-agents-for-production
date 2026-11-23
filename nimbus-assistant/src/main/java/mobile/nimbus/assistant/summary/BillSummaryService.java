package mobile.nimbus.assistant.summary;

import java.util.List;
import java.util.Optional;

import mobile.nimbus.assistant.BillingClient;
import mobile.nimbus.assistant.BillingClient.Bill;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Service;

/** Summarises a customer's last three bills for the adviser who has the customer on the line. */
@Service
public class BillSummaryService {

    static final String SYSTEM = """
            You help Nimbus Mobile call-centre advisers. An adviser has a customer on the line \
            and ten seconds to read. Use only the bills you are given. Amounts are in Indian rupees.""";

    static final String REQUEST = """
            Here are the customer's last {count} bills, oldest first.

            {bills}
            Summarise them for the adviser: what changed, what is owed, and anything unusual.""";

    private final BillingClient billing;

    private final ChatClient chatClient;

    public BillSummaryService(BillingClient billing, ChatClient.Builder builder) {
        this.billing = billing;
        this.chatClient = builder.defaultSystem(SYSTEM)
            .defaultOptions(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
            .build();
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
        // The provider enforces the schema itself, instead of reading it as text in the prompt.
        BillSummary summary = about(bills).call().entity(BillSummary.class, spec -> spec.useProviderStructuredOutput());
        return Optional.of(BillSummaryView.of(customerId, bills, summary));
    }

    private ChatClient.ChatClientRequestSpec about(List<Bill> bills) {
        return this.chatClient.prompt()
            .user(user -> user.text(REQUEST).param("count", bills.size()).param("bills", BillText.of(bills)));
    }
}
