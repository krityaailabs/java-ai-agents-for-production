import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Adds up a file of requests made during a rollout (section 24): one line per request, its status
 * and its time in seconds, as curl writes them with -w '%{http_code} %{time_total}\n'. Status 000
 * means that curl got no answer at all.
 *
 *   java labs/s24/Load.java load.txt
 */
public class Load {

    public static void main(String[] args) throws IOException {
        List<String[]> rows = Files.readAllLines(Path.of(args[0])).stream()
            .map(String::strip)
            .map(line -> line.split("\\s+"))
            .filter(parts -> parts.length == 2)
            .toList();
        List<String[]> failed = rows.stream().filter(parts -> !parts[0].equals("200")).toList();
        System.out.printf("requests %d, answered 200: %d, failed: %d%n", rows.size(), rows.size() - failed.size(), failed.size());
        for (String[] parts : failed) {
            System.out.printf("failed: status %s after %.1f s%n", parts[0], Double.parseDouble(parts[1]));
        }
    }
}
