package mobile.nimbus.assistant;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AskController {

    public record AskRequest(int customerId, String question) {
    }

    public record AskResponse(String answer) {
    }

    private static final String SYSTEM = """
            You are the billing assistant for Nimbus Mobile call-centre agents. \
            Answer only from tool results. If a tool gives you nothing, say you could not find it. \
            Amounts are in Indian rupees. Reply in at most two sentences.""";

    private final ChatClient chatClient;

    private final BillTools billTools;

    public AskController(ChatClient.Builder builder, BillTools billTools) {
        this.chatClient = builder.defaultSystem(SYSTEM).build();
        this.billTools = billTools;
    }

    @PostMapping("/ask")
    public AskResponse ask(@RequestBody AskRequest request) {
        String answer = this.chatClient.prompt()
            .user("Customer id: " + request.customerId() + "\n" + request.question())
            .tools(this.billTools)
            .call()
            .content();
        return new AskResponse(answer);
    }
}
