import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Compares where the route put each letter with the sheet of the right teams.
 * Run from the repository root, after the route has emptied the inbox:
 *   java labs/s20/Score.java nimbus-integration/letters/out nimbus-integration/samples/letters.tsv
 * Every folder under the first argument is a team; every file in it is a letter that went there.
 */
public class Score {

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args[0]);
        Map<String, String> right = new TreeMap<>();
        for (String line : Files.readAllLines(Path.of(args[1]))) {
            String[] cells = line.split("\t");
            if (!cells[0].equals("letter")) {
                right.put(cells[0], cells[1]);
            }
        }
        Map<String, String> got = new TreeMap<>();
        try (Stream<Path> files = Files.walk(out)) {
            files.filter(Files::isRegularFile).filter(f -> f.getFileName().toString().endsWith(".txt"))
                .forEach(f -> got.put(f.getFileName().toString().replace(".txt", ""), out.relativize(f.getParent()).toString().replace('\\', '/')));
        }
        int hits = 0;
        for (var letter : right.entrySet()) {
            String where = got.getOrDefault(letter.getKey(), "(nowhere)");
            if (where.equals(letter.getValue())) {
                hits++;
            }
            else {
                System.out.println("wrong  " + letter.getKey() + "  belongs to " + letter.getValue() + ", went to " + where);
            }
        }
        System.out.println("right  " + hits + " of " + right.size());
    }
}
