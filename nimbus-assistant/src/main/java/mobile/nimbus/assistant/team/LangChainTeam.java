package mobile.nimbus.assistant.team;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.AgenticServices;
import dev.langchain4j.agentic.observability.AgentListener;
import dev.langchain4j.agentic.observability.AgentResponse;
import dev.langchain4j.agentic.supervisor.SupervisorAgent;
import dev.langchain4j.agentic.supervisor.SupervisorResponseStrategy;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiResponsesChatModel;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import dev.langchain4j.service.tool.ToolExecutionErrorHandler;
import dev.langchain4j.service.tool.ToolExecutor;
import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.meter.LangChainCalls;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The same supervisor with the same two specialists, on LangChain4j. This framework has types
 * for both: an agent is a method with an annotation, and a supervisor is built from a model
 * and a list of agents. How the supervisor asks its model, and what it does with the answers,
 * is the framework's code and the framework's text.
 */
@Component
public class LangChainTeam implements Design {

    /** The specialist for bills: an interface. The framework writes the class, with a tool loop in it. */
    public interface BillsAgent {

        @UserMessage("{{question}}")
        @Agent(name = "askBills", description = Supervisor.BILLS, outputKey = "bills")
        String answer(@V("question") String question);

    }

    /** The specialist for rules is code of ours. For the framework that is an agent like any other. */
    public static final class RulesAgent {

        /** What the customer is told when the rules cannot be read: that the question is passed on. No code passes it to a person. */
        static final String PASSED_ON = "I cannot answer this here, so I have passed your question on to an adviser. "
                + "You do not need to ask again.";

        private final Specialists specialists;

        RulesAgent(Specialists specialists) {
            this.specialists = specialists;
        }

        @Agent(name = "askRules", description = Supervisor.RULES, outputKey = "rules")
        public String answer(@V("question") String question) {
            // A failure becomes a sentence for the customer, and the framework sees no exception.
            try {
                return this.specialists.rules(question).answer();
            }
            catch (RuntimeException failed) {
                return PASSED_ON;
            }
        }

    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ChatModel model;

    private final TeamParts parts;

    private final Specialists specialists;

    private final SupervisorResponseStrategy strategy;

    public LangChainTeam(TeamParts parts, Specialists specialists,
            @Value("${spring.ai.openai.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${spring.ai.openai.api-key}") String apiKey, @Value("${spring.ai.openai.responses.model}") String model,
            @Value("${nimbus.team.langchain4j.response-strategy}") String strategy, LangChainCalls calls,
            @Value("${nimbus.routes.loop.effort:}") String effort) {
        this.parts = parts;
        this.specialists = specialists;
        this.strategy = SupervisorResponseStrategy.valueOf(strategy.toUpperCase(Locale.ROOT));
        // The same provider, model and address as every other model call of this service: in replay, the recordings.
        this.model = OpenAiResponsesChatModel.builder()
            .baseUrl(baseUrl)
            .apiKey(apiKey)
            .modelName(model)
            .reasoningEffort(effort == null || effort.isBlank() ? "low" : effort)
            .store(false)
            // Section 23: every call of this model is observed and priced like the others.
            .listeners(calls)
            .build();
    }

    @Override
    public String name() {
        return "langchain4j";
    }

    @Override
    public Reply answer(int customerId, String question) {
        var hops = new CopyOnWriteArrayList<String>();
        // The agents are made for one request, because the tools of one request know whose bills are meant.
        BillsAgent bills = AgenticServices.agentBuilder(BillsAgent.class)
            .chatModel(this.model)
            .systemMessage(this.parts.instructions("bills-v1"))
            .tools(tools(customerId))
            // Our tools turn every failure into a sentence for the model. Should one throw all the same: arguments
            // that cannot be read reach the model as the exception's text, and any other exception ends the call.
            // LangChain4j 1.24.1 asks for both handlers to be named: its defaults are to change.
            .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
            .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocationUnlessVisibleToLlm())
            .build();
        SupervisorAgent supervisor = AgenticServices.supervisorBuilder()
            .chatModel(this.model)
            .subAgents(bills, new RulesAgent(this.specialists))
            .responseStrategy(this.strategy)
            // Our supervisor's instructions, as the text that the planner reads after its own: the same rules
            // (keep every amount as a specialist wrote it, pass on what nobody can answer, three sentences).
            .supervisorContext(this.parts.instructions("supervisor-v1"))
            .listener(new AgentListener() {

                @Override
                public void afterAgentInvocation(AgentResponse response) {
                    hops.add(response.agentName() + response.inputs() + " => "
                            + TeamParts.shortened(String.valueOf(response.output())));
                }

                @Override
                public boolean inheritedBySubagents() {
                    return true;
                }
            })
            .build();
        String answer = supervisor.invoke(question);
        // The framework can hand back no text at all. For the customer that is an empty reply, and it is counted as one.
        return new Reply(answer == null ? "" : answer, "ANSWERED", List.copyOf(hops));
    }

    /** Our tools as this framework wants tools: a specification for the model, and an executor that takes the model's arguments. */
    private Map<ToolSpecification, ToolExecutor> tools(int customerId) {
        var tools = new LinkedHashMap<ToolSpecification, ToolExecutor>();
        for (Tool tool : this.parts.billTools()) {
            if (!tool.available()) {
                continue; // as in our loop: a tool that cannot be described is not offered
            }
            ObjectNode described = JSON.createObjectNode().put("name", tool.name()).put("description", tool.description());
            described.set("parameters", JSON.readTree(tool.parameters()));
            tools.put(ToolSpecification.fromJson(described.toString()),
                    (request, memoryId) -> TeamParts.told(tool, request.arguments(), customerId));
        }
        return tools;
    }

}
