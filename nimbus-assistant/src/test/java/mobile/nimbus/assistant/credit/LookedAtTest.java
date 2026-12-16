package mobile.nimbus.assistant.credit;

import static org.assertj.core.api.Assertions.assertThat;

import mobile.nimbus.assistant.loop.Parked;
import mobile.nimbus.assistant.loop.Proposal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;

/**
 * What the trail keeps of the calls a model made before it proposed (record 0010): only the calls whose results the
 * model had read, kept as they came even when the model sent arguments that are not JSON, and never at the price
 * of the proposal itself.
 */
class LookedAtTest {

    static final String CHECKED = CreditsTest.CHECKED;

    /** A run as the loop saves it: the customer's message, then the model's replies and the tools' results, in order. */
    static Parked parkedWith(String conversation) {
        return new Parked("run-1", 1042, "Take the roaming pack off my bill.",
                new Proposal("c3", "proposeCredit", "{\"billId\":90311,\"chargeCode\":\"ROAM\",\"amount\":399}", CHECKED),
                "{\"format\":1,\"id\":\"run-1\",\"conversation\":[" + conversation + "]}");
    }

    static final String CUSTOMER = "{\"type\":\"message\",\"role\":\"user\",\"content\":\"Take the roaming pack off my bill.\"}";

    static String call(String id, String name, String arguments) {
        return "{\"type\":\"function_call\",\"call_id\":\"" + id + "\",\"name\":\"" + name + "\",\"arguments\":" + arguments + "}";
    }

    static String output(String id, String output) {
        return "{\"type\":\"function_call_output\",\"call_id\":\"" + id + "\",\"output\":" + output + "}";
    }

    @Test
    void callsWhoseArgumentsWereNotJsonAreKeptAsSentAndCallsOfTheProposingReplyAreLeftOut() {
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c1", "recentBills", "\"{\\\"count\\\":1\""), output("c1", "\"The arguments were not valid JSON.\""),
                call("c2", "recentBills", "\"{\\\"count\\\":1}\""), output("c2", "\"[{\\\"billId\\\":90311}]\""),
                "{\"type\":\"reasoning\",\"id\":\"rs_1\"}",
                call("c3", "proposeCredit", "\"{}\""), call("c4", "recentBills", "\"{\\\"count\\\":3}\""),
                output("c4", "\"read after the proposal\""))));

        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).path("argumentsAsSent").asString()).isEqualTo("{\"count\":1");
        assertThat(calls.get(0).has("arguments")).isFalse();
        assertThat(calls.get(1).path("arguments").path("count").asInt()).isEqualTo(1);
        assertThat(calls.get(1).path("result").asString()).isEqualTo("[{\"billId\":90311}]");
        // c4 came in the reply that proposed: its result arrived after the proposal, so the model had not read it.
        assertThat(calls.toString()).doesNotContain("read after the proposal");
    }

    @Test
    void aCallOfTheReplyThatProposesIsLeftOutEvenWhenItStandsBeforeTheProposal() {
        // One reply of the model with two calls, the proposal second. The loop saves the reply first and the results after
        // it, so the first call's result is in the run, and the model had not read it when it proposed.
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c1", "recentBills", "\"{\\\"count\\\":1}\""), call("c3", "proposeCredit", "\"{}\""),
                output("c1", "\"read after the proposal\""))));

        assertThat(calls).isEmpty();
    }

    @Test
    void theFingerprintIsTheSha256OfTheTextAndNotAConstant() {
        // The value that every SHA-256 tool prints for "abc": the trail's fingerprint can be checked without this code.
        assertThat(MadeWith.fingerprint("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(MadeWith.fingerprint("abd")).isNotEqualTo(MadeWith.fingerprint("abc"));
    }

    @Test
    void aCallThatGotNoResultIsKeptWithoutOneAndNotWithAnEmptyOne() {
        // An earlier reply with two calls, of which only the first got a result; then the reply that proposes.
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c0", "recentBills", "\"{}\""), call("c1", "recentBills", "\"{\\\"count\\\":2}\""),
                output("c0", "\"[]\""), call("c3", "proposeCredit", "\"{}\""))));

        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).path("result").asString()).isEqualTo("[]");
        assertThat(calls.get(1).path("result").isNull()).isTrue();
    }

    @Test
    void aResultLongerThanTheLimitIsCutAndSaysHowLongItWas() {
        String longResult = "x".repeat(Credits.MAX_RESULT + 10);
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c1", "recentBills", "\"{}\""), output("c1", "\"" + longResult + "\""), call("c3", "proposeCredit", "\"{}\""))));

        JsonNode one = calls.get(0);
        assertThat(one.path("result").asString()).hasSize(Credits.MAX_RESULT);
        assertThat(one.path("resultLength").asInt()).isEqualTo(Credits.MAX_RESULT + 10);
        // The number itself: a larger one would put whole documents into the trail without a test that says so.
        assertThat(one.path("resultCutAfter").asInt()).isEqualTo(4000);
    }

    @Test
    void aRunWithoutTheProposalsCallSaysSoInsteadOfListingEveryCall() {
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c1", "recentBills", "\"{}\""), output("c1", "\"[]\""))));

        assertThat(calls.asString()).isEqualTo("the proposal's call is not in the saved run");
    }

    @Test
    void aRunThatCannotBeReadStillGivesAProposalAndTheTrailSaysWhy() {
        DriverManagerDataSource database = TestDatabase.fresh();
        Credits credits = TestDatabase.credits(database);
        Parked unreadable = new Parked("run-2", 1042, "Take the roaming pack off my bill.",
                new Proposal("c3", "proposeCredit", "{}", CHECKED), "not a saved run");

        // The warning for it is expected here, and nowhere else in this module's tests.
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(Credits.class);
        logger.setLevel(ch.qos.logback.classic.Level.ERROR);
        try {
            credits.park(unreadable);
        }
        finally {
            logger.setLevel(null);
        }

        assertThat(credits.find("run-2")).isPresent();
        String detail = JdbcClient.create(database).sql("SELECT detail FROM asst_credit_audit WHERE credit_id = 'run-2'").query(String.class).single();
        assertThat(Credits.JSON.readTree(detail).path("lookedAt").asString()).startsWith("the run could not be read");
    }

    /** A phone's emoji is one character to a reader and two to Java. A cut between the two would leave half of it. */
    @Test
    void theCutNeverFallsInsideACharacter() {
        String faces = "\ud83d\ude00".repeat(Credits.MAX_RESULT + 1);
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c1", "recentBills", "\"{}\""), output("c1", "\"" + faces + "\""), call("c3", "proposeCredit", "\"{}\""))));

        String kept = calls.get(0).path("result").asString();
        assertThat(kept).isEqualTo("\ud83d\ude00".repeat(Credits.MAX_RESULT));
    }

    @Test
    void anOutputThatIsNullIsNoResultAndNotTheWordNull() {
        JsonNode calls = Credits.lookedAt(parkedWith(String.join(",", CUSTOMER,
                call("c1", "recentBills", "\"{}\""), output("c1", "null"), call("c3", "proposeCredit", "\"{}\""))));

        assertThat(calls.get(0).path("result").isNull()).isTrue();
    }
}
