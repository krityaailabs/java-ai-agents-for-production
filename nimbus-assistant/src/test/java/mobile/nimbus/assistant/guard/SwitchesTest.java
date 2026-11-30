package mobile.nimbus.assistant.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import mobile.nimbus.assistant.loop.AgentLoop;
import mobile.nimbus.assistant.loop.AgentLoop.Run;
import mobile.nimbus.assistant.loop.AgentLoop.StopReason;
import mobile.nimbus.assistant.loop.Budget;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Usage;
import mobile.nimbus.assistant.loop.Tool;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The kill switches: where they stand, what a run does when one is pressed, and what happens when they cannot be read. */
class SwitchesTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    final DriverManagerDataSource database = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");

    final JdbcClient jdbc;

    /** A clock that the test moves. */
    final Instant[] now = { Instant.parse("2026-11-30T10:00:00Z") };

    final Switches switches;

    SwitchesTest() {
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(this.database);
        this.jdbc = JdbcClient.create(this.database);
        this.switches = new Switches(this.jdbc, Duration.ofSeconds(30), Duration.ofMillis(500), new Clock() {
            public Instant instant() {
                return SwitchesTest.this.now[0];
            }

            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }
        });
    }

    static Reply asksForBills(int n) {
        return new Reply(200, List.of(JSON.readTree("{\"type\": \"function_call\", \"call_id\": \"c" + n
                + "\", \"name\": \"recentBills\", \"arguments\": \"{\\\"n\\\": " + n + "}\"}")), new Usage(100, 10), null);
    }

    /** A tool whose first call presses the switch, as an operator might while the run is going on. */
    class PressesTheSwitch implements Tool {

        final AtomicInteger ran = new AtomicInteger();

        public String name() {
            return "recentBills";
        }

        public String description() {
            return "Bills.";
        }

        public String parameters() {
            return "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}";
        }

        public String call(JsonNode arguments, int customerId) {
            this.ran.incrementAndGet();
            SwitchesTest.this.switches.press(Switches.MODEL, false, "Answers about bills look wrong.", "ops.lead");
            return "[]";
        }
    }

    @Test
    void aSwitchNobodyPressedIsOnAndEveryPressIsKept() {
        // schema.sql wrote a first row for each switch.
        assertThat(this.switches.on(Switches.CREDITS)).isTrue();
        this.switches.press(Switches.CREDITS, false, "A customer found a way round the screen.", "ops.lead");
        this.now[0] = this.now[0].plusSeconds(600);
        this.switches.press(Switches.CREDITS, true, "Screen repaired and tested.", "ops.lead");
        assertThat(this.switches.on(Switches.CREDITS)).isTrue();
        assertThat(this.jdbc.sql("SELECT COUNT(*) FROM asst_switch").query(Integer.class).single()).isEqualTo(3 + 2);
        assertThat(this.switches.all()).extracting(Switches.Position::name, Switches.Position::on, Switches.Position::reason)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("model", true, "Installed."),
                    org.assertj.core.groups.Tuple.tuple("selfservice", true, "Installed."),
                    org.assertj.core.groups.Tuple.tuple("credits", true, "Screen repaired and tested."));
    }

    @Test
    void aSwitchWhoseRowsAreGoneIsOff() {
        this.jdbc.sql("DELETE FROM asst_switch WHERE name = 'credits'").update();
        assertThat(this.switches.on(Switches.CREDITS)).isFalse();
        assertThat(this.switches.on(Switches.MODEL)).isTrue();
    }

    @Test
    void aRunThatIsGoingOnStopsBeforeItsNextModelCall() {
        var calls = new ArrayList<Integer>();
        Model real = (instructions, conversation, tools, timeout) -> {
            calls.add(calls.size() + 1);
            return asksForBills(calls.size());
        };
        var tool = new PressesTheSwitch();
        Model switched = (instructions, conversation, tools, timeout) -> this.switches.on(Switches.MODEL)
                ? real.call(instructions, conversation, tools, timeout) : Reply.offBySwitch();
        var loop = new AgentLoop(switched, List.of(tool), new Budget(6, 100_000, Duration.ofSeconds(10), true));

        Run run = loop.run(1042, "Is my bill paid?");

        // One model call, the tool, and then the switch: no second call reached the model.
        assertThat(calls).containsExactly(1);
        assertThat(tool.ran).hasValue(1);
        assertThat(run.stop()).isEqualTo(StopReason.SWITCHED_OFF);
        assertThat(run.answer()).startsWith("Our assistant is switched off at the moment");
    }

    @Test
    void theCreditAgentsSwitchStopsOnlyItsOwnModelAndTheSwitchForEveryModelStopsBoth() {
        var calls = new AtomicInteger();
        Model real = (instructions, conversation, tools, timeout) -> {
            calls.incrementAndGet();
            return asksForBills(1);
        };
        // As the service wires it: the agent's own switch in front of the model that asks the switch for every model.
        Model everyModel = (instructions, conversation, tools, timeout) -> this.switches.on(Switches.MODEL)
                ? real.call(instructions, conversation, tools, timeout) : Reply.offBySwitch();
        Model credits = this.switches.guarded(Switches.CREDITS, everyModel);
        Model other = this.switches.guarded(Switches.SELF_SERVICE, everyModel);
        this.switches.press(Switches.CREDITS, false, "Proposals look wrong.", "ops.lead");
        assertThat(credits.call("x", List.of(), List.of(), Duration.ofSeconds(1)).switchedOff()).isTrue();
        assertThat(other.call("x", List.of(), List.of(), Duration.ofSeconds(1)).switchedOff()).isFalse();
        this.switches.press(Switches.MODEL, false, "Everything stops.", "ops.lead");
        assertThat(other.call("x", List.of(), List.of(), Duration.ofSeconds(1)).switchedOff()).isTrue();
        assertThat(calls).hasValue(1);
    }

    @Test
    void whenTheTableCannotBeReadTheLastPositionCountsForThirtySecondsAndThenTheSwitchIsOff() {
        assertThat(this.switches.on(Switches.MODEL)).isTrue();
        this.jdbc.sql("DROP TABLE asst_switch").update();
        this.now[0] = this.now[0].plusSeconds(30);
        assertThat(this.switches.on(Switches.MODEL)).isTrue();
        this.now[0] = this.now[0].plusSeconds(1);
        assertThat(this.switches.on(Switches.MODEL)).isFalse();
        // A switch that was never read before the table went is not trusted to be on.
        assertThat(this.switches.on(Switches.CREDITS)).isFalse();
    }

    @Test
    void aDatabaseThatDoesNotAnswerInTimeIsADatabaseThatCannotBeRead() {
        var slow = new java.util.concurrent.atomic.AtomicBoolean();
        var hanging = new org.springframework.jdbc.datasource.DelegatingDataSource(this.database) {
            @Override
            public java.sql.Connection getConnection() throws java.sql.SQLException {
                if (slow.get()) {
                    try {
                        Thread.sleep(5_000);
                    }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.getConnection();
            }
        };
        var switches = new Switches(JdbcClient.create(hanging), Duration.ofSeconds(30), Duration.ofMillis(200), java.time.Clock.systemUTC());
        assertThat(switches.on(Switches.MODEL)).isTrue();
        slow.set(true);
        long started = System.nanoTime();
        // Within the thirty seconds: the last position read counts, and the caller waited only for the read limit.
        assertThat(switches.on(Switches.MODEL)).isTrue();
        assertThat(switches.on(Switches.CREDITS)).isFalse();
        assertThat(System.nanoTime() - started).isLessThan(2_000_000_000L);
    }

    @Test
    void aShutDoorAnswersWithOurSentenceAndLetsReadingThrough() throws Exception {
        var door = new SwitchController.Door(this.switches, Switches.CREDITS);
        this.switches.press(Switches.CREDITS, false, "Proposals look wrong.", "ops.lead");

        var post = new MockHttpServletRequest("POST", "/credits");
        var response = new MockHttpServletResponse();
        assertThat(door.preHandle(post, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(JSON.readTree(response.getContentAsString()).path("answer").asString()).isEqualTo(SwitchController.SHUT);

        assertThat(door.preHandle(new MockHttpServletRequest("GET", "/credits/run-1"), new MockHttpServletResponse(), new Object())).isTrue();
        // A stream that ends comes back through the door; it is not asked again, and its response is not touched.
        var ending = new MockHttpServletRequest("POST", "/credits");
        ending.setDispatcherType(jakarta.servlet.DispatcherType.ASYNC);
        assertThat(door.preHandle(ending, new MockHttpServletResponse(), new Object())).isTrue();
    }

}
