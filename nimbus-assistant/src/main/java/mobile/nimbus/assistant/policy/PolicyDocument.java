package mobile.nimbus.assistant.policy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * One policy document of the company, as it lies in the repository: a few lines about the
 * document, and then its text in Markdown.
 *
 * @param id the name the document is known by; it stays the same from version to version
 * @param audience PUBLIC for everybody, INTERNAL for advisers only
 * @param version which edition of the document this is
 * @param effective the date from which this version applies
 * @param status CURRENT, or WITHDRAWN for a version that no longer applies
 * @param body the text, without the lines at the top
 */
public record PolicyDocument(String id, String title, String audience, String version, String effective, String status,
        String body) {

    /** Reads every Markdown file in a folder, in the order of their names. */
    public static List<PolicyDocument> readAll(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            var documents = new ArrayList<PolicyDocument>();
            for (Path file : files.filter(path -> path.toString().endsWith(".md")).sorted().toList()) {
                documents.add(parse(Files.readString(file, StandardCharsets.UTF_8)));
            }
            return documents;
        }
        catch (IOException failed) {
            throw new UncheckedIOException("cannot read the policy documents in " + folder.toAbsolutePath(), failed);
        }
    }

    /** The lines between the two rows of dashes are "name: value" pairs. Everything after them is the text. */
    static PolicyDocument parse(String file) {
        String text = file.replace("\r\n", "\n");
        if (!text.startsWith("---\n")) {
            throw new IllegalArgumentException("a policy document must start with a line of three dashes");
        }
        int end = text.indexOf("\n---\n", 4);
        if (end < 0) {
            throw new IllegalArgumentException("the lines about a policy document must end with a line of three dashes");
        }
        Map<String, String> about = new HashMap<>();
        for (String line : text.substring(4, end).split("\n")) {
            int colon = line.indexOf(':');
            if (colon < 0) {
                throw new IllegalArgumentException("expected \"name: value\" at the top of a policy document: " + line);
            }
            about.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
        }
        String status = required(about, "status");
        if (!status.equals("CURRENT") && !status.equals("WITHDRAWN")) {
            // A misspelled status must not decide, silently, whether a document is still in force.
            throw new IllegalArgumentException("the status of a policy document is CURRENT or WITHDRAWN, not " + status);
        }
        return new PolicyDocument(required(about, "id"), required(about, "title"), required(about, "audience"),
                required(about, "version"), required(about, "effective"), status, text.substring(end + 5).strip());
    }

    private static String required(Map<String, String> about, String name) {
        String value = about.get(name);
        if (value == null || value.isBlank()) {
            // A document that does not say who may read it is not guessed to be public.
            throw new IllegalArgumentException("a policy document must say its " + name);
        }
        return value;
    }
}
