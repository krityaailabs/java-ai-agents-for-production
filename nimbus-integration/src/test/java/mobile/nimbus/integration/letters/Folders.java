package mobile.nimbus.integration.letters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/** The inbox and the teams' folders of one test, in a temporary folder. */
final class Folders {

    final Path root;

    Folders() {
        try {
            this.root = Files.createTempDirectory("letters");
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    Path inbox() {
        return this.root.resolve("inbox");
    }

    Path out() {
        return this.root.resolve("out");
    }

    void drop(String letterId, String text) {
        try {
            Files.createDirectories(inbox());
            // Written under another name first, as a mail gateway would, so the route never reads half a letter.
            Path part = inbox().resolve(letterId + ".part");
            Files.writeString(part, text, StandardCharsets.UTF_8);
            Files.move(part, inbox().resolve(letterId + ".txt"));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** The letters in one folder below out, by name. */
    List<String> in(String folder) {
        Path dir = out().resolve(folder);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            // Not the files that the route is still writing (".writing-…"): a letter counts once it has its own name.
            return files.filter(Files::isRegularFile).map(f -> f.getFileName().toString())
                .filter(name -> !name.startsWith(".")).sorted().toList();
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    boolean inboxIsEmpty() {
        try (Stream<Path> files = Files.list(inbox())) {
            return files.noneMatch(f -> f.getFileName().toString().endsWith(".txt"));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static void waitFor(BooleanSupplier condition, Duration atMost) {
        long end = System.nanoTime() + atMost.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("still not so after " + atMost);
            }
            try {
                Thread.sleep(50);
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        }
    }
}
