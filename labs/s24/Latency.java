import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * How long the real calls behind the recordings took (section 24): every recording keeps the time
 * of the call it was made from. Only the recordings of sections 0 to 16 are read, so that the
 * numbers do not move when later sections add their own.
 *
 *   java labs/s24/Latency.java nimbus-assistant/src/main/resources/replay
 */
public class Latency {

    private static final Pattern NAME = Pattern.compile("s(\\d\\d)-.*\\.json");

    private static final Pattern PATH = Pattern.compile("\"path\"\\s*:\\s*\"([^\"]*)\"");

    private static final Pattern ELAPSED = Pattern.compile("\"elapsedMs\"\\s*:\\s*(\\d+)");

    public static void main(String[] args) throws IOException {
        List<Long> answers = new ArrayList<>();
        List<Long> embeddings = new ArrayList<>();
        try (Stream<Path> files = Files.list(Path.of(args[0]))) {
            for (Path file : files.toList()) {
                Matcher name = NAME.matcher(file.getFileName().toString());
                if (!name.matches() || Integer.parseInt(name.group(1)) > 16) {
                    continue;
                }
                String text = Files.readString(file);
                Matcher path = PATH.matcher(text);
                Matcher elapsed = ELAPSED.matcher(text);
                if (!path.find() || !elapsed.find() || Long.parseLong(elapsed.group(1)) == 0) {
                    continue;
                }
                (path.group(1).contains("embeddings") ? embeddings : answers).add(Long.parseLong(elapsed.group(1)));
            }
        }
        print("answers", answers);
        print("embeddings", embeddings);
    }

    private static void print(String what, List<Long> millis) {
        List<Long> sorted = millis.stream().sorted().toList();
        int n = sorted.size();
        long median = n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
        System.out.printf("%-10s %5d calls  median %5d ms  99th %5d ms  slowest %5d ms%n", what, n, median,
                sorted.get((int) (0.99 * n)), sorted.get(n - 1));
    }
}
