package mobile.nimbus.assistant.guard;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** The recordings that the measurements of this section read: the ones docs/guard/recordings-measured.txt names. */
final class Measured {

    static final Path LIST = Path.of("../docs/guard/recordings-measured.txt");

    private Measured() {
    }

    /** In the order of their names, which is the order in which they were recorded. */
    static List<Path> recordings() throws IOException {
        List<String> labels = Files.readAllLines(LIST).stream().filter(line -> !line.startsWith("#") && !line.isBlank())
            .map(label -> label.strip() + "-").toList();
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/replay"))) {
            return files.filter(file -> labels.stream().anyMatch(file.getFileName().toString()::startsWith)).sorted().toList();
        }
    }

}
