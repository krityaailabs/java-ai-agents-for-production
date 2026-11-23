package mobile.nimbus.assistant.assist;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import mobile.nimbus.assistant.assist.PendingDecisions.Parked;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallConfirmationRequiredException;
import org.springframework.ai.model.tool.ToolCallDecision;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.ai.model.tool.ToolCallDecisions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The adviser asks a question about the customer on the line. The model may look things up itself. */
@RestController
public class AssistController {

    /**
     * @param conversation null for the first question of a call; afterwards the id the first answer returned
     */
    public record Question(int customerId, String question, String conversation) {

        public Question(int customerId, String question) {
            this(customerId, question, null);
        }
    }

    /** Something the model wants to do and may not do without a person's yes. */
    public record Proposal(String tool, String arguments) {
    }

    /**
     * Token counts cover every model call made for this one question so far.
     *
     * @param awaitingDecision null for an ordinary answer; otherwise the id to send the adviser's decision to
     * @param proposals what the model wants to do, for the adviser to read before deciding
     * @param conversation the id to send with the next question of the same call
     */
    public record Answer(String answer, int promptTokens, int completionTokens, String awaitingDecision,
            List<Proposal> proposals, String conversation) {
    }

    public record Decision(boolean allow) {
    }

    static final String SYSTEM = """
            You are the billing assistant for Nimbus Mobile call-centre advisers. \
            The adviser has one customer on the line, and the tools already know which one. \
            You cannot look up any other customer. Answer only from tool results. \
            Amounts are in Indian rupees. Reply in at most three sentences.""";

    /** Added to the system text only when older turns are replaced by a summary. */
    static final String ABOUT_SUMMARIES = """
             Older parts of this conversation may have been replaced by a summary. \
            What the summary reports the customer as saying was said in this conversation, \
            and you may repeat it as the customer's statement.""";

    private final String system;

    private final ChatModel chatModel;

    private final ToolCallingManager toolCalls;

    private final PendingDecisions pending;

    private final Conversations conversations;

    private final ToolCallback[] tools;

    private final String model;

    public AssistController(ChatModel chatModel, ToolCallingManager toolCalls, PendingDecisions pending,
            Conversations conversations, BillingTools tools, LeanBillingTools leanTools, PaymentTools payments,
            @Value("${nimbus.assist.lean-tools:false}") boolean lean,
            @Value("${nimbus.assist.memory.summarise:false}") boolean summarise,
            @Value("${nimbus.assist.memory.explain-summaries:true}") boolean explainSummaries,
            @Value("${spring.ai.openai.responses.model}") String model) {
        this.chatModel = chatModel;
        this.system = summarise && explainSummaries ? SYSTEM + ABOUT_SUMMARIES : SYSTEM;
        this.model = model;
        this.toolCalls = toolCalls;
        this.pending = pending;
        this.conversations = conversations;
        // The JVM returns a class's methods in no promised order. We sort the tools by name, so that
        // the same question is the same request, byte for byte, on every run and every machine.
        this.tools = Arrays.stream(ToolCallbacks.from(lean ? leanTools : tools, payments))
            .sorted(Comparator.comparing(tool -> tool.getToolDefinition().name()))
            .toArray(ToolCallback[]::new);
    }

    @PostMapping("/assist")
    public ResponseEntity<Answer> assist(@RequestBody Question question) {
        String conversation = question.conversation();
        if (conversation == null) {
            conversation = this.conversations.open(question.customerId());
        }
        else if (!this.conversations.belongsTo(conversation, question.customerId())) {
            // Unknown, or about another customer: the answer is the same, so nobody learns which.
            return ResponseEntity.notFound().build();
        }
        this.conversations.add(conversation, new UserMessage(question.question()));
        ChatOptions options = OpenAiResponsesChatOptions.builder()
            .model(this.model)
            .reasoningEffort("low")
            .toolCallbacks(this.tools)
            // The customer comes from our own request. The model never sees this map and cannot change it.
            .toolContext(Map.of(BillingTools.CUSTOMER_ID, question.customerId()))
            .build();
        // The model remembers nothing. Everything said in this conversation so far is sent again.
        var messages = new ArrayList<Message>();
        messages.add(new SystemMessage(this.system));
        messages.addAll(this.conversations.messages(conversation));
        return ResponseEntity.ok(carryOn(conversation, new Prompt(messages, options), 0, 0));
    }

    /**
     * The adviser's yes or no to what the model proposed. The id in the address is the key of this
     * one operation: however often the request arrives, the decision is carried out once, and
     * every caller gets the answer of that one time.
     */
    @PostMapping("/assist/decisions/{id}")
    public ResponseEntity<Answer> decide(@PathVariable String id, @RequestBody Decision decision) {
        return ResponseEntity.of(this.pending.decideOnce(id, parked -> carryOut(parked, decision)));
    }

    private Answer carryOut(Parked parked, Decision decision) {
        // One decision for every tool call in the paused reply, each named by the call's id.
        ToolCallDecision[] decisions = ToolCallDecisions.toolCallKeys(parked.reply().getResult().getOutput())
            .stream()
            .map(call -> decision.allow() ? ToolCallDecision.allow(call)
                    : ToolCallDecision.deny(call, "The adviser did not allow this. Nothing was changed."))
            .toArray(ToolCallDecision[]::new);
        ToolExecutionResult result = this.toolCalls.executeToolCalls(parked.prompt(), parked.reply(),
                ToolCallDecisions.of(decisions));
        remember(parked.conversation(), parked.reply(), result);
        var prompt = new Prompt(result.conversationHistory(), parked.prompt().getOptions());
        return carryOn(parked.conversation(), prompt, parked.promptTokens(), parked.completionTokens());
    }

    /**
     * The tool loop, written out: call the model, run the tools it asks for, call it again with
     * their results, until it answers in words. If a tool needs a person's yes, the loop stops
     * and the conversation is put aside.
     */
    private Answer carryOn(String conversation, Prompt prompt, int promptTokens, int completionTokens) {
        while (true) {
            ChatResponse reply = this.chatModel.call(prompt);
            Usage usage = reply.getMetadata().getUsage();
            promptTokens += usage.getPromptTokens();
            completionTokens += usage.getCompletionTokens();
            if (!reply.hasToolCalls()) {
                this.conversations.add(conversation, reply.getResult().getOutput());
                this.conversations.turnEnded(conversation);
                return new Answer(reply.getResult().getOutput().getText(), promptTokens, completionTokens, null,
                        List.of(), conversation);
            }
            try {
                ToolExecutionResult result = this.toolCalls.executeToolCalls(prompt, reply);
                remember(conversation, reply, result);
                prompt = new Prompt(result.conversationHistory(), prompt.getOptions());
            }
            catch (ToolCallLimitExceededException tooMany) {
                // The model kept asking for tools. We stop here, with what it has cost so far.
                String stopped = "I stopped before finishing, because this question needed more look-ups "
                        + "than one question is allowed. Please ask for less at a time.";
                this.conversations.add(conversation, new AssistantMessage(stopped));
                return new Answer(stopped, promptTokens, completionTokens, null, List.of(), conversation);
            }
            catch (ToolCallConfirmationRequiredException needsAPerson) {
                String id = this.pending.park(new Parked(conversation, prompt, reply, promptTokens, completionTokens));
                List<Proposal> proposals = reply.getResult()
                    .getOutput()
                    .getToolCalls()
                    .stream()
                    .map(call -> new Proposal(call.name(), call.arguments()))
                    .toList();
                return new Answer("Nothing has been changed yet. The adviser must allow or refuse what is proposed.",
                        promptTokens, completionTokens, id, proposals, conversation);
            }
        }
    }

    /** A round of tool calls is two messages: what the model asked for, and what our tools answered. */
    private void remember(String conversation, ChatResponse reply, ToolExecutionResult result) {
        this.conversations.add(conversation, reply.getResult().getOutput());
        this.conversations.add(conversation, result.conversationHistory().getLast());
    }
}
