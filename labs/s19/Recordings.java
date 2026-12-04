import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What the outage agent's recorded model calls cost and took: one line for each recorded call
 * about a tower, from the files in nimbus-assistant/src/main/resources/replay. Run from the
 * repository root, with Java 21 and nothing else:
 *
 *   java labs/s19/Recordings.java T-4117
 *   java labs/s19/Recordings.java T-4117 v2      (only the calls made with the second instructions)
 *
 * The numbers are the provider's own: the usage it reported, and how long the call took when
 * it was recorded.
 */
public class Recordings {

    private static final Pattern INPUT = Pattern.compile("\"input_tokens\"\\s*:\\s*([0-9]+)");

    private static final Pattern OUTPUT = Pattern.compile("\"output_tokens\"\\s*:\\s*([0-9]+)");

    private static final Pattern ELAPSED = Pattern.compile("\"elapsedMs\"\\s*:\\s*([0-9]+)");

    public static void main(String[] args) throws IOException {
        String tower = args.length > 0 ? args[0] : "T-4117";
        String only = args.length > 1 ? args[1] : null;
        List<Path> files;
        try (Stream<Path> all = Files.list(Path.of("nimbus-assistant/src/main/resources/replay"))) {
            files = all.filter(file -> file.getFileName().toString().startsWith("s19-")).sorted().toList();
        }
        System.out.println("file                          instructions  call  input  output  ms");
        var rows = new ArrayList<long[]>();
        for (Path file : files) {
            String text = Files.readString(file);
            if (!text.contains("Tower " + tower + ":")) {
                continue;
            }
            String version = text.contains("three hours is 180 minutes") ? "v2" : "v1";
            if (only != null && !only.equals(version)) {
                continue;
            }
            // The first call has the question only; the second also has the tool's result.
            String call = text.contains("function_call_output") ? "2" : "1";
            long input = number(INPUT, text);
            long output = number(OUTPUT, text);
            long ms = number(ELAPSED, text);
            rows.add(new long[] { input, output, ms });
            System.out.printf("%-29s %-13s %-5s %-6d %-7d %d%n", file.getFileName(), version, call, input, output, ms);
        }
        long input = rows.stream().mapToLong(row -> row[0]).sum();
        long output = rows.stream().mapToLong(row -> row[1]).sum();
        long ms = rows.stream().mapToLong(row -> row[2]).sum();
        System.out.printf("%d calls: %d input tokens, %d output tokens, %d ms in all%n", rows.size(), input, output, ms);
    }

    private static long number(Pattern pattern, String text) {
        // The last match is the response's: the request has no usage, and the response comes after it.
        Matcher matcher = pattern.matcher(text);
        long found = 0;
        while (matcher.find()) {
            found = Long.parseLong(matcher.group(1));
        }
        return found;
    }
}
