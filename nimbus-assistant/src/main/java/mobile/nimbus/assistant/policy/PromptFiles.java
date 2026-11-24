package mobile.nimbus.assistant.policy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Instructions for the model, one file for each version, in src/main/resources/prompts. A
 * version that has been in production is never edited: a change is a new file, so that the old
 * and the new one can be run side by side.
 */
@Component
public class PromptFiles {

    private final Map<String, String> texts = new ConcurrentHashMap<>();

    /**
     * The text of one file, for example "policy-v1". The lines of the file are joined by one
     * space, so the file can have one sentence on a line, and the model still gets one paragraph.
     */
    public String text(String name) {
        return this.texts.computeIfAbsent(name, PromptFiles::read);
    }

    private static String read(String name) {
        if (!name.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("not the name of a file of instructions: " + name);
        }
        var file = new ClassPathResource("prompts/" + name + ".txt");
        if (!file.exists()) {
            throw new IllegalArgumentException("there are no instructions called " + name + " (prompts/" + name + ".txt)");
        }
        try {
            return file.getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .collect(Collectors.joining(" "));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
