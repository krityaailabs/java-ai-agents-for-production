package mobile.nimbus.assistant.loop;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import tools.jackson.databind.JsonNode;

/**
 * What each tool of the tools server looked like when this assistant was tried with it. A tool's
 * description and parameters are sent to our model with every question: they are a part of our
 * prompt that another team writes. The pin is a fingerprint of those words. When the server
 * lists the tool with other words, the tool is not offered until a person has read the change.
 *
 * @param pins for each offered tool, by name, the fingerprint of its description and parameters
 */
@ConfigurationProperties("nimbus.loop")
public record ToolPins(Map<String, String> pins) {

    /** The pin of this tool, or null: a tool that nobody pinned is a tool that nobody tried. */
    String of(String tool) {
        return this.pins == null ? null : this.pins.get(tool);
    }

    /** The fingerprint of a tool as a server lists it: of what the model will read, and of nothing else. */
    static String fingerprint(JsonNode listed) {
        String read = listed.path("name").asString() + "\n" + listed.path("description").asString() + "\n"
                + listed.path("inputSchema");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(read.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

}
