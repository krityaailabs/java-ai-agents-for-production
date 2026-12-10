package mobile.nimbus.assistant.meter;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.ModelWire.Settings;
import mobile.nimbus.assistant.loop.Tool;
import tools.jackson.databind.JsonNode;

/**
 * The model of every hand-written loop, observed. Spring AI observes the calls of its own chat
 * model; nobody observes {@link ModelWire}, which talks to the provider with the JDK's HTTP
 * client. Every class that asks for a {@link Model} gets this one, so no loop has to change.
 */
public class MeteredModel implements Model {

    private static final ModelCall.Convention CONVENTION = new ModelCall.Convention();

    private final ModelWire wire;

    private final ObservationRegistry registry;

    private final Settings settings;

    public MeteredModel(ModelWire wire, ObservationRegistry registry) {
        this(wire, registry, Settings.AS_BEFORE);
    }

    /** @param settings how every call of the hand-written loops is made: the route called loop */
    public MeteredModel(ModelWire wire, ObservationRegistry registry, Settings settings) {
        this.wire = wire;
        this.registry = registry;
        this.settings = settings;
    }

    @Override
    public Reply call(String instructions, List<JsonNode> conversation, List<Tool> tools, Duration timeout) {
        var call = new ModelCall(this.wire.model());
        Observation observation = Observation.createNotStarted(CONVENTION, () -> call, this.registry).start();
        try (Observation.Scope scope = observation.openScope()) {
            Reply reply = this.wire.call(instructions, conversation, tools, timeout, this.settings);
            call.reply(reply);
            if (reply.failed()) {
                // The loop does not throw for a failed call: it reads the error. The meter counts it as one.
                observation.error(new ModelCallFailed(reply.status(), reply.error()));
            }
            return reply;
        }
        catch (RuntimeException failed) {
            observation.error(failed);
            throw failed;
        }
        finally {
            observation.stop();
        }
    }

    /** A call to the provider that some code of ours makes by hand, with the JDK's HTTP client. */
    @FunctionalInterface
    public interface ByHand {

        HttpResponse<String> send() throws IOException, InterruptedException;
    }

    /**
     * Section two's clients call the provider by hand and go through no {@link Model}. They send their
     * call through here, so it is the same observation as every other: nothing they send or get changes.
     */
    public static HttpResponse<String> byHand(ObservationRegistry registry, String model, ByHand sending)
            throws IOException, InterruptedException {
        var call = new ModelCall(model);
        Observation observation = Observation.createNotStarted(CONVENTION, () -> call, registry).start();
        try (Observation.Scope scope = observation.openScope()) {
            HttpResponse<String> response = sending.send();
            Reply reply = ModelWire.read(response.statusCode(), response.body());
            call.reply(reply);
            if (reply.failed()) {
                observation.error(new ModelCallFailed(reply.status(), reply.error()));
            }
            return response;
        }
        catch (IOException | InterruptedException | RuntimeException failed) {
            observation.error(failed);
            throw failed;
        }
        finally {
            observation.stop();
        }
    }

    /** Stands for a call that came back with an error, so that the meter's error tag says which kind. */
    static final class ModelCallFailed extends RuntimeException {

        ModelCallFailed(int status, String error) {
            super(status == 0 ? "no answer" : "HTTP " + status, null, false, false);
        }
    }
}
