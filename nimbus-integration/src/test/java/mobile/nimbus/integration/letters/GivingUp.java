package mobile.nimbus.integration.letters;

/**
 * The route waits less long than the agent takes. What happens next depends on what the route does
 * with a failed letter.
 */
final class GivingUp {

    static final String TRIAGE = """
            {"letterId":"L-1","team":"billing","customerId":1042,"billId":null,"question":"Is my bill paid?","dropped":[]}""";

    static void slowAgent(StubAgent agent) {
        agent.answers.put("/internal/letters/triage", TRIAGE);
        agent.answers.put("/internal/letters/draft", """
                {"letterId":"$letterId","customerId":1042,"stop":"ANSWERED","answer":"Paid.","modelCalls":2,"toolCalls":1,"millis":5000,"repeat":false}""");
        agent.delays.put("/internal/letters/draft", 600L);
    }

    private GivingUp() {
    }
}
