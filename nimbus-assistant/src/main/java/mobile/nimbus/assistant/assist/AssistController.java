package mobile.nimbus.assistant.assist;

import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import mobile.nimbus.assistant.assist.PendingDecisions.Waiting;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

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

    public static final String SYSTEM = """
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

    private final JsonMapper json;

    private final ToolCallingManager toolCalls;

    private final PendingDecisions pending;

    private final Conversations conversations;

    private final ToolCallback[] tools;

    /** Null while the assistant uses its own bill tools. */
    private final SyncMcpToolCallbackProvider serverTools;

    private final ToolCallback[] paymentTools;

    private final String model;

    public AssistController(ChatModel chatModel, ToolCallingManager toolCalls, PendingDecisions pending,
            Conversations conversations, JsonMapper json, BillingTools tools, LeanBillingTools leanTools, PaymentTools payments,
            @Value("${nimbus.assist.lean-tools:false}") boolean lean,
            @Value("${nimbus.assist.bill-tools:own}") String billTools, ObjectProvider<SyncMcpToolCallbackProvider> serverTools,
            @Value("${nimbus.assist.memory.summarise:false}") boolean summarise,
            @Value("${nimbus.assist.memory.explain-summaries:true}") boolean explainSummaries,
            @Value("${spring.ai.openai.responses.model}") String model) {
        this.chatModel = chatModel;
        this.system = summarise && explainSummaries ? SYSTEM + ABOUT_SUMMARIES : SYSTEM;
        this.model = model;
        this.toolCalls = toolCalls;
        this.pending = pending;
        this.json = json;
        this.conversations = conversations;
        // The JVM returns a class's methods in no promised order. We sort the tools by name, so that
        // the same question is the same request, byte for byte, on every run and every machine.
        this.tools = Arrays.stream(ToolCallbacks.from(lean ? leanTools : tools, payments))
            .sorted(Comparator.comparing(tool -> tool.getToolDefinition().name()))
            .toArray(ToolCallback[]::new);
        this.paymentTools = ToolCallbacks.from(payments);
        this.serverTools = billTools.equals("server") ? serverTools.getObject() : null;
    }

    /**
     * The tools of one request. With nimbus.assist.bill-tools=server the bill tools are the tools
     * server's, asked for through Spring AI's MCP client for this request, and the payment tool is
     * still our own.
     */
    private ToolCallback[] toolsOfThisRequest() {
        if (this.serverTools == null) {
            return this.tools;
        }
        return Stream.concat(Arrays.stream(this.serverTools.getToolCallbacks()), Arrays.stream(this.paymentTools))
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
        Optional<String> open = this.pending.openIn(conversation);
        if (open.isPresent()) {
            // The conversation ends with a tool call that has no result yet. Nothing can follow it.
            // The id is sent again, so that a screen that lost it can still decide.
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new Answer("A proposal in this conversation is still waiting for the adviser's decision. "
                        + "Allow or refuse it first.", 0, 0, open.get(), List.of(), conversation));
        }
        this.conversations.add(conversation, new UserMessage(question.question()));
        // The model remembers nothing. Everything said in this conversation so far is sent again.
        var messages = new ArrayList<Message>();
        messages.add(new SystemMessage(this.system));
        messages.addAll(this.conversations.messages(conversation));
        return ResponseEntity.ok(carryOn(conversation, new Prompt(messages, options(question.customerId())), 0, 0));
    }

    private ChatOptions options(int customerId) {
        return OpenAiResponsesChatOptions.builder()
            .model(this.model)
            .reasoningEffort("low")
            .toolCallbacks(toolsOfThisRequest())
            // The customer comes from our own request. The model never sees this map and cannot change it.
            .toolContext(Map.of(BillingTools.CUSTOMER_ID, customerId))
            .build();
    }

    /**
     * The adviser's yes or no to what the model proposed. The id in the address is the key of this
     * one operation. One request carries the decision out. Every later request for the same id
     * gets the answer of that one time.
     */
    @PostMapping("/assist/decisions/{id}")
    public ResponseEntity<Answer> decide(@PathVariable String id, @RequestBody Decision decision) {
        Waiting waiting = this.pending.find(id).orElse(null);
        if (waiting == null || !this.conversations.isOpen(waiting.conversation())) {
            // Never issued, or its conversation is gone. A decision cannot outlive its conversation.
            return ResponseEntity.notFound().build();
        }
        if (this.pending.claim(id, decision.allow())) {
            try {
                Answer answer = carryOut(waiting, decision);
                this.pending.done(id, this.json.writeValueAsString(answer));
                return ResponseEntity.ok(answer);
            }
            catch (RuntimeException brokeOff) {
                // The tool may have run or not. We do not know, so we do not let anybody try again.
                this.pending.failed(id);
                throw brokeOff;
            }
        }
        Waiting earlier = this.pending.find(id).orElseThrow();
        return switch (earlier.status()) {
            case PendingDecisions.DONE -> ResponseEntity.ok(this.json.readValue(earlier.outcome(), Answer.class));
            case PendingDecisions.FAILED -> conflict(earlier, "This decision broke off while it was being carried out. "
                    + "It is not known whether anything was changed. Check the bill before doing anything else.");
            default -> conflict(earlier, "This decision is being carried out right now. Ask again in a moment.");
        };
    }

    private static ResponseEntity<Answer> conflict(Waiting waiting, String why) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new Answer(why, waiting.promptTokens(), waiting.completionTokens(), null, List.of(),
                    waiting.conversation()));
    }

    private Answer carryOut(Waiting waiting, Decision decision) {
        String conversation = waiting.conversation();
        // Everything needed to go on is in the database: the conversation, and at its end the
        // model's reply that asked for the tool.
        List<Message> said = this.conversations.messages(conversation);
        var asked = (AssistantMessage) said.getLast();
        var messages = new ArrayList<Message>();
        messages.add(new SystemMessage(this.system));
        messages.addAll(said.subList(0, said.size() - 1));
        var prompt = new Prompt(messages, options(this.conversations.customerOf(conversation)));
        // One decision for every tool call in the paused reply, each named by the call's id.
        ToolCallDecision[] decisions = ToolCallDecisions.toolCallKeys(asked)
            .stream()
            .map(call -> decision.allow() ? ToolCallDecision.allow(call)
                    : ToolCallDecision.deny(call, "The adviser did not allow this. Nothing was changed."))
            .toArray(ToolCallDecision[]::new);
        ToolExecutionResult result = this.toolCalls.executeToolCalls(prompt, new ChatResponse(List.of(new Generation(asked))),
                ToolCallDecisions.of(decisions));
        this.conversations.add(conversation, result.conversationHistory().getLast());
        return carryOn(conversation, new Prompt(result.conversationHistory(), prompt.getOptions()),
                waiting.promptTokens(), waiting.completionTokens());
    }

    /**
     * The tool loop, written out: call the model, run the tools it asks for, call it again with
     * their results, until it answers in words. If a tool needs a person's yes, the loop stops
     * and a row in the database says that the conversation is waiting.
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
                // The model's request goes into the conversation now. Its result follows after the decision.
                this.conversations.add(conversation, reply.getResult().getOutput());
                String id = this.pending.park(conversation, promptTokens, completionTokens);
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
