package mobile.nimbus.assistant.team;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import mobile.nimbus.assistant.loop.Tool;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Component;

/**
 * The same supervisor with the same two specialists, on Spring AI. The framework has no type
 * for a supervisor or for a specialist. It has a tool loop, and a tool can be anything: here a
 * tool of the supervisor is a second ChatClient call, which has tools of its own.
 */
@Component
public class SpringAiTeam implements Design {

    private final ChatClient chatClient;

    private final TeamParts parts;

    private final Specialists specialists;

    public SpringAiTeam(ChatClient.Builder builder, TeamParts parts, Specialists specialists) {
        this.chatClient = builder.build();
        this.parts = parts;
        this.specialists = specialists;
    }

    @Override
    public String name() {
        return "springai";
    }

    @Override
    public Reply answer(int customerId, String question) {
        var hops = new CopyOnWriteArrayList<String>();
        List<ToolCallback> specialists = List.of(
                new Asked(new Specialist("askBills", Supervisor.BILLS, this::askBills), customerId, hops),
                new Asked(new Specialist("askRules", Supervisor.RULES, (customer, asked) -> this.specialists.rules(asked).answer()),
                        customerId, hops));
        String answer = this.chatClient.prompt()
            .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
            .system(this.parts.instructions("supervisor-v1"))
            .user(question)
            .toolCallbacks(specialists)
            .call()
            .content();
        // The framework can hand back no text at all. For the customer that is an empty reply, and it is counted as one.
        return new Reply(answer == null ? "" : answer, "ANSWERED", List.copyOf(hops));
    }

    /** The specialist for bills on this framework: one more ChatClient call, with the bill tools and its own instructions. */
    private String askBills(int customerId, String question) {
        // As in our loop, a tool that cannot be described is not offered.
        List<ToolCallback> tools = this.parts.billTools().stream()
            .filter(Tool::available)
            .<ToolCallback>map(tool -> new Asked(tool, customerId, null))
            .toList();
        String answer = this.chatClient.prompt()
            .options(OpenAiResponsesChatOptions.builder().reasoningEffort("low"))
            .system(this.parts.instructions("bills-v1"))
            .user(question)
            .toolCallbacks(tools)
            .call()
            .content();
        // A specialist with no text has not answered: the supervisor's model is told so, as for a failure.
        return answer == null ? TeamParts.UNAVAILABLE : answer;
    }

    /**
     * One of our tools as the framework wants a tool: a definition for the model, and a method
     * that takes the model's arguments as text. The customer is not among the arguments. It is
     * a field of this object, which is made for one request.
     *
     * @param hops where a call of the supervisor is noted; null for a tool of a specialist
     */
    private record Asked(Tool tool, int customerId, List<String> hops) implements ToolCallback {

        @Override
        public ToolDefinition getToolDefinition() {
            return new DefaultToolDefinition(this.tool.name(), this.tool.description(), this.tool.parameters());
        }

        @Override
        public String call(String arguments) {
            String told = TeamParts.told(this.tool, arguments, this.customerId);
            if (this.hops != null) {
                this.hops.add("supervisor -> " + this.tool.name() + arguments + " => " + TeamParts.shortened(told));
            }
            return told;
        }
    }

}
