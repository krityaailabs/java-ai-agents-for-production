package mobile.nimbus.assistant.guard;

import java.time.Duration;
import java.util.List;

import mobile.nimbus.assistant.loop.Model;
import mobile.nimbus.assistant.loop.ModelWire;
import mobile.nimbus.assistant.loop.ModelWire.Reply;
import mobile.nimbus.assistant.loop.Tool;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The model that every part of this service is given: the real one, behind the switch for every
 * model call. Whatever asks for a {@link Model} gets this one, so no hand-written loop can be built without it.
 * The framework's chat model, which the adviser's assistant uses, is another bean and is not switched here.
 */
@Primary
@Component
public class SwitchedModel implements Model {

    private final ModelWire wire;

    private final Switches switches;

    public SwitchedModel(ModelWire wire, Switches switches) {
        this.wire = wire;
        this.switches = switches;
    }

    @Override
    public Reply call(String instructions, List<JsonNode> conversation, List<Tool> tools, Duration timeout) {
        return this.switches.on(Switches.MODEL) ? this.wire.call(instructions, conversation, tools, timeout) : Reply.offBySwitch();
    }

}
