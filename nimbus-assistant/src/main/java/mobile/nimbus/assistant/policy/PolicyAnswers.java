package mobile.nimbus.assistant.policy;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

/** Answers a customer's question about the company's plans, fees and rules. */
@Service
public class PolicyAnswers {

    public record Answer(String answer) {
    }

    private static final String SYSTEM = """
            You are the assistant of Nimbus Mobile, a mobile network operator in India. \
            You answer customers' questions about our plans, fees and rules. \
            Amounts are in Indian rupees. Reply in at most three sentences.""";

    private final ChatClient chatClient;

    public PolicyAnswers(ChatClient.Builder builder) {
        this.chatClient = builder.defaultSystem(SYSTEM).build();
    }

    public Answer answer(String question) {
        return new Answer(this.chatClient.prompt().user(question).call().content());
    }
}
