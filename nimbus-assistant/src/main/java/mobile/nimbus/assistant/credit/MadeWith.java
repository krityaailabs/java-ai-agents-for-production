package mobile.nimbus.assistant.credit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the credit agent is made of at this moment: the model it asks for, its instructions and the
 * tools it offers, each tool with the pin of the words the model reads. It goes into the trail with
 * every proposal, so that whoever answers for a credit later can say what proposed it.
 */
@Component
public class MadeWith {

    private final String model;

    private final CreditSettings settings;

    public MadeWith(@Value("${spring.ai.openai.responses.model}") String model, CreditSettings settings) {
        this.model = model;
        this.settings = settings;
    }

    /**
     * As it goes into the trail. The instructions as a fingerprint of the text the agent's loop is built with: the text
     * is in the code, under version control. The tools as configured, each with the pin that its words must fit to be
     * offered at all: a tool whose words have changed is left out of the request. So this lists what was configured,
     * not what was offered: a tool the model called was offered, a tool it did not call may not have been (record 0010).
     */
    ObjectNode describe() {
        ObjectNode made = Credits.JSON.createObjectNode().put("modelAskedFor", this.model)
            .put("instructions", fingerprint(CreditAgent.INSTRUCTIONS));
        ObjectNode tools = made.putObject("toolPins");
        this.settings.offeredTools().forEach(name -> tools.put(name, this.settings.pins().getOrDefault(name, "")));
        return made;
    }

    static String fingerprint(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

}
