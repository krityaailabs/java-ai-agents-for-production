package mobile.nimbus.lines;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The recorded examples of contracts/provisioning, at the top of the repository: what the platform really said. */
final class Recorded {

    static final Path CONTRACT = Path.of("..", "contracts", "provisioning");

    /** One case: what was sent, and the status and the body that came back. */
    record Example(String name, String what, String request, boolean nowAndThen, int status, Path responseFile) {

        String response() {
            return read(this.responseFile);
        }

    }

    private Recorded() {
    }

    static List<Example> examples() {
        List<Example> examples = new ArrayList<>();
        for (JsonNode one : JsonMapper.shared().readTree(read(CONTRACT.resolve("examples.json")))) {
            examples.add(new Example(one.path("name").asString(), one.path("what").asString(),
                    read(CONTRACT.resolve(one.path("request").asString())), one.path("nowAndThen").asBoolean(false),
                    one.path("status").asInt(), CONTRACT.resolve(one.path("response").asString())));
        }
        return examples;
    }

    static Example example(String name) {
        return examples().stream().filter(one -> one.name().equals(name)).findFirst().orElseThrow();
    }

    /** For the probe in the mode that writes: the status that the platform answered with for this case. */
    static void status(String name, int status) {
        JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        Path list = CONTRACT.resolve("examples.json");
        JsonNode examples = json.readTree(read(list));
        for (JsonNode one : examples) {
            if (one.path("name").asString().equals(name)) {
                ((ObjectNode) one).put("status", status);
            }
        }
        try {
            // The same line endings on every operating system.
            Files.writeString(list, json.writeValueAsString(examples).replace("\r\n", "\n") + "\n");
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

}
