package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;

/** A tool result is sent again only while the question it was fetched for is being answered. */
class ExpiredToolResultsTest {

    private final SessionService sessions = DefaultSessionService.builder()
        .sessionRepository(InMemorySessionRepository.builder().build())
        .build();

    private static ToolResponseMessage result(String callId, String data) {
        return ToolResponseMessage.builder().responses(List.of(new ToolResponse(callId, "recentBills", data))).build();
    }

    private static AssistantMessage asksFor(String callId) {
        return AssistantMessage.builder()
            .toolCalls(List.of(new AssistantMessage.ToolCall(callId, "function", "recentBills", "{\"count\":1}")))
            .build();
    }

    @Test
    void theResultOfAnEarlierQuestionIsReplacedAndTheResultOfThisQuestionIsKept() {
        var conversations = new Conversations(this.sessions, null, 0, false, "", true);
        String id = conversations.open(1042);
        conversations.add(id, new UserMessage("Is the newest bill paid?"));
        conversations.add(id, asksFor("call-1"));
        conversations.add(id, result("call-1", "unpaid"));
        conversations.add(id, new AssistantMessage("No, it is unpaid."));
        conversations.add(id, new UserMessage("And now?"));
        conversations.add(id, asksFor("call-2"));
        conversations.add(id, result("call-2", "paid"));

        List<Message> sent = conversations.messages(id);

        assertThat(((ToolResponseMessage) sent.get(2)).getResponses().getFirst().responseData())
            .isEqualTo(Conversations.EXPIRED);
        assertThat(((ToolResponseMessage) sent.get(2)).getResponses().getFirst().id()).isEqualTo("call-1");
        assertThat(((ToolResponseMessage) sent.get(6)).getResponses().getFirst().responseData()).isEqualTo("paid");
        // Nothing was changed in the conversation itself. Only what is sent differs.
        assertThat(((ToolResponseMessage) this.sessions.getMessages(id).get(2)).getResponses().getFirst().responseData())
            .isEqualTo("unpaid");
    }

    @Test
    void withExpiryOffEverythingIsSentAsItWasStored() {
        var conversations = new Conversations(this.sessions, null, 0, false, "", false);
        String id = conversations.open(1042);
        conversations.add(id, new UserMessage("Is the newest bill paid?"));
        conversations.add(id, asksFor("call-1"));
        conversations.add(id, result("call-1", "unpaid"));
        conversations.add(id, new AssistantMessage("No, it is unpaid."));
        conversations.add(id, new UserMessage("And now?"));

        assertThat(((ToolResponseMessage) conversations.messages(id).get(2)).getResponses().getFirst().responseData())
            .isEqualTo("unpaid");
    }
}
