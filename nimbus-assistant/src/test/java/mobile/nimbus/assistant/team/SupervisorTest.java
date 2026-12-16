package mobile.nimbus.assistant.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import mobile.nimbus.assistant.loop.Budget;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import mobile.nimbus.assistant.loop.Tool;
import mobile.nimbus.assistant.policy.PolicyAnswers;
import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.team.Specialists.HandBack;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The supervisor on our own loop, with a model that a test plays. No provider, no tools
 * server, no documents: what is tested is who is asked what, and what is handed back.
 */
class SupervisorTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static final Budget ROOMY = new Budget(6, 1_000_000, Duration.ofSeconds(30), true, 1);

    /** A reply in which the model asks for tools: name, arguments, name, arguments, ... */
    static Reply asksFor(String... namesAndArguments) {
        var calls = new ArrayList<JsonNode>();
        for (int i = 0; i < namesAndArguments.length; i += 2) {
            calls.add(JSON.createObjectNode().put("type", "function_call").put("call_id", "call_" + i)
                .put("name", namesAndArguments[i]).put("arguments", namesAndArguments[i + 1]));
        }
        return new Reply(200, List.copyOf(calls), new Usage(100, 10), null);
    }

    static Reply says(String text) {
        ObjectNode message = JSON.createObjectNode().put("type", "message");
        message.putArray("content").addObject().put("type", "output_text").put("text", text);
        return new Reply(200, List.of(message), new Usage(50, 5), null);
    }

    static String question(String text) {
        return JSON.createObjectNode().put("question", text).toString();
    }

    /** The bill tool of these tests: it returns one bill, and notes for whom it was asked. */
    static class AmountDue implements Tool {

        final List<Integer> askedFor = new CopyOnWriteArrayList<>();

        @Override
        public String name() {
            return "amountDue";
        }

        @Override
        public String description() {
            return "What the customer owes.";
        }

        @Override
        public String parameters() {
            return "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}";
        }

        @Override
        public String call(JsonNode arguments, int customerId) {
            this.askedFor.add(customerId);
            return "{\"billId\":90311,\"amountDue\":1249.62,\"dueDate\":\"2026-11-05\",\"status\":\"UNPAID\"}";
        }
    }

    /**
     * A model for two roles, told apart by the instructions each role speaks with. The
     * supervisor asks whom the test says, then answers with what the test says. The specialist
     * for bills calls its tool once and repeats the amount.
     */
    static Model played(Reply supervisorAsks, UnaryOperator<List<String>> supervisorAnswers, List<String> sentToAnyModel) {
        return (instructions, conversation, tools, timeout) -> {
            conversation.forEach(item -> sentToAnyModel.add(item.toString()));
            List<String> results = conversation.stream().filter(item -> item.has("output"))
                .map(item -> item.path("output").asString()).toList();
            if (instructions.equals("team-supervisor-v1")) {
                return results.isEmpty() ? supervisorAsks : says(String.join(" ", supervisorAnswers.apply(results)));
            }
            return results.isEmpty() ? asksFor("amountDue", "{}") : says("You owe ₹1,249.62, due on 2026-11-05.");
        };
    }

    static Supervisor supervisor(Model model, AmountDue tool, UnaryOperator<String> rules) {
        return supervisor(model, tool, rules, "data");
    }

    static Supervisor supervisor(Model model, AmountDue tool, UnaryOperator<String> rules, String handBack) {
        // The instructions of a role are the name of its file: enough for the model above to know who is speaking.
        var parts = new TeamParts(model, List.of(tool), name -> name, ROOMY, ROOMY);
        var specialists = new Specialists(parts, question -> {
            String answer = rules.apply(question);
            return new HandBack(true, answer, Specialists.amounts(answer));
        });
        return new Supervisor(parts, specialists, handBack);
    }

    @Test
    void theCustomerReachesTheSpecialistsToolAndNoModelIsSentTheNumber() {
        var tool = new AmountDue();
        var sent = new CopyOnWriteArrayList<String>();
        Model model = played(asksFor("askBills", question("What do I owe?")), results -> results, sent);

        supervisor(model, tool, question -> "unused").answer(1042, "What do I owe right now?");

        assertThat(tool.askedFor).containsExactly(1042);
        assertThat(sent).noneMatch(item -> item.contains("1042"));
    }

    @Test
    void twoSpecialistsThatAreAskedInOneReplyWorkAtTheSameTime() {
        // Each specialist waits until the other has begun. One after the other, the first would wait in vain until
        // its time-out, and the test fails.
        var bothBegan = new CountDownLatch(2);
        var sawTheOther = new CopyOnWriteArrayList<Boolean>();
        var tool = new AmountDue() {

            @Override
            public String call(JsonNode arguments, int customerId) {
                bothBegan.countDown();
                sawTheOther.add(await(bothBegan));
                return super.call(arguments, customerId);
            }
        };
        Model model = played(asksFor("askBills", question("What do I owe?"), "askRules", question("What if I pay late?")),
                results -> results, new CopyOnWriteArrayList<>());

        supervisor(model, tool, question -> {
            bothBegan.countDown();
            sawTheOther.add(await(bothBegan));
            return "A late payment fee of ₹100 is added.";
        }).answer(1042, "What do I owe right now, and what happens if I pay late?");

        assertThat(sawTheOther).containsExactly(true, true);
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Test
    void aSpecialistThatBreaksIsASentenceForTheSupervisorAndTheRunEndsAsARun() {
        var told = new CopyOnWriteArrayList<String>();
        Model model = played(asksFor("askRules", question("What if I pay late?")), results -> {
            told.addAll(results);
            return List.of("An adviser will get back to you.");
        }, new CopyOnWriteArrayList<>());

        Design.Reply reply = supervisor(model, new AmountDue(), question -> {
            throw new IllegalStateException("the document store is down");
        }).answer(1042, "What happens if I pay late?");

        assertThat(told).singleElement().asString().startsWith("This information cannot be fetched at the moment.");
        assertThat(told).noneMatch(sentence -> sentence.contains("document store"));
        assertThat(reply.ended()).isEqualTo("ANSWERED_WITHOUT_DATA");
    }

    /** The supervisor of these tests says what its specialist said: the words, or the answer field of the data. */
    static List<String> repeated(List<String> results) {
        return results.stream().map(result -> result.startsWith("{") ? JSON.readTree(result).path("answer").asString() : result)
            .toList();
    }

    @Test
    void anAmountThatTheSpecialistVouchesForReachesTheCustomerWhenItComesBackAsData() {
        Model asWords = played(asksFor("askBills", question("What do I owe?")), SupervisorTest::repeated, new CopyOnWriteArrayList<>());
        Model asData = played(asksFor("askBills", question("What do I owe?")), SupervisorTest::repeated, new CopyOnWriteArrayList<>());

        Design.Reply words = supervisor(asWords, new AmountDue(), question -> "unused", "words").answer(1042, "What do I owe?");
        Design.Reply data = supervisor(asData, new AmountDue(), question -> "unused", "data").answer(1042, "What do I owe?");

        // In words, the supervisor's check finds ₹1,249.62 in no tool result of its own run.
        assertThat(words.ended()).isEqualTo("UNVERIFIED");
        assertThat(words.answer()).doesNotContain("1,249.62");
        // As data, the same amount is a number in the result of askBills.
        assertThat(data.ended()).isEqualTo("ANSWERED");
        assertThat(data.answer()).contains("₹1,249.62");
    }

    /** The bills specialist of these tests: it calls its tool once, then says what the test says. */
    private static HandBack billsSaying(String finalAnswer, Budget budget) {
        Model model = (instructions, conversation, tools, timeout) ->
                conversation.stream().anyMatch(item -> item.has("output")) ? says(finalAnswer) : asksFor("amountDue", "{}");
        var parts = new TeamParts(model, List.of(new AmountDue()), name -> name, budget, budget);
        return new Specialists(parts, question -> new HandBack(true, "unused", List.of())).bills(1042, "What do I owe?");
    }

    @Test
    void theBillsSpecialistVouchesForTheAmountsOfAnAnswerThatItsCheckPassed() {
        HandBack back = billsSaying("You owe ₹1,249.62.", ROOMY);

        assertThat(back.answered()).isTrue();
        assertThat(back.amounts()).usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
            .containsExactly(new BigDecimal("1249.62"));
    }

    @Test
    void theBillsSpecialistVouchesForNothingWhenItsLoopDidNotEndAnswered() {
        // ₹999 is in no tool result, so the check holds the answer back and the loop ends UNVERIFIED.
        HandBack back = billsSaying("You owe ₹999.", ROOMY);

        assertThat(back.answered()).isFalse();
        assertThat(back.amounts()).isEmpty();
    }

    @Test
    void theBillsSpecialistVouchesForNothingWhenItsCheckIsSwitchedOff() {
        // The loop ends ANSWERED, but nobody compared the amounts with the tool results, so nothing is vouched for.
        HandBack back = billsSaying("You owe ₹1,249.62.", new Budget(6, 1_000_000, Duration.ofSeconds(30), false, 1));

        assertThat(back.answered()).isTrue();
        assertThat(back.amounts()).isEmpty();
    }

    @Test
    void theRulesSpecialistVouchesOnlyForAmountsThatStandInThePiecesItWasGiven() {
        PolicyAnswers answers = mock(PolicyAnswers.class);
        var piece = new Hit("late-1", 1.0, "late-payment", "2", "Late fee", "1", "customer", "A late fee of ₹100 is added.");
        when(answers.pieces(any(), any())).thenReturn(List.of(piece));
        when(answers.answer(any(), any(), any(), any()))
            .thenReturn(new PolicyAnswers.Answer("The fee is ₹100, and ₹250 as a deposit.", true, List.of()));
        var parts = new TeamParts((instructions, conversation, tools, timeout) -> says("unused"), List.of(new AmountDue()), name -> name,
                ROOMY, ROOMY);

        HandBack back = new Specialists(parts, answers, "prompt").rules("What if I pay late?");

        assertThat(back.amounts()).usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
            .containsExactly(new BigDecimal("100"));
    }

    @Test
    void springAisToolsAskForTheCustomerOfTheRequestAndNotForAFixedOne() {
        var tool = new AmountDue();

        new SpringAiTeam.Asked(tool, 2077, null).call("{}");

        assertThat(tool.askedFor).containsExactly(2077);
    }

}
