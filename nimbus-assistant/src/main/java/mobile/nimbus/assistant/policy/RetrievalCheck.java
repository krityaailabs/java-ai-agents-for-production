package mobile.nimbus.assistant.policy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import mobile.nimbus.assistant.policy.PolicyIndex.Hit;
import mobile.nimbus.assistant.policy.PolicyIndex.How;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Measures the search alone, with no answer written: for a list of questions of which we know
 * the piece that answers them, was that piece found, and in which place?
 */
@Service
public class RetrievalCheck {

    /** One line of the sheet: a question, and the piece that holds its answer. */
    public record Expected(String question, String document, String section) {
    }

    /**
     * @param place the place of the expected piece in the list that the search returned, counted
     * from 1; 0 if it is not in the list
     */
    public record Line(Expected expected, int place, List<Hit> found) {
    }

    /**
     * @param first how many questions had the expected piece in first place
     * @param inList how many had it anywhere in the list
     * @param meanReciprocalRank the average of 1 / place, with 0 for a piece that was not found:
     * 1.0 means always first, 0.5 means second on average
     */
    public record Result(How how, int listLength, int questions, int first, int inList, double meanReciprocalRank,
            List<Line> lines) {
    }

    private final PolicyIndex index;

    private final Path sheet;

    public RetrievalCheck(PolicyIndex index, @Value("${nimbus.policies.questions}") String sheet) {
        this.index = index;
        this.sheet = Path.of(sheet);
    }

    public Result run(How how, int listLength) {
        var lines = new ArrayList<Line>();
        int first = 0;
        int inList = 0;
        double reciprocal = 0;
        for (Expected expected : read(this.sheet)) {
            // Every question on the sheet is one a customer could ask, so the search is the customer's.
            List<Hit> found = this.index.search(expected.question(), listLength, how, Reader.CUSTOMER);
            int place = 0;
            for (int i = 0; i < found.size() && place == 0; i++) {
                Hit hit = found.get(i);
                if (hit.document().equals(expected.document()) && hit.section().equals(expected.section())) {
                    place = i + 1;
                }
            }
            first += place == 1 ? 1 : 0;
            inList += place > 0 ? 1 : 0;
            reciprocal += place > 0 ? 1.0 / place : 0;
            lines.add(new Line(expected, place, found));
        }
        return new Result(how, listLength, lines.size(), first, inList, lines.isEmpty() ? 0 : reciprocal / lines.size(),
                lines);
    }

    /** The sheet is a text file: question, document and section on a line, with tabs between them. */
    static List<Expected> read(Path sheet) {
        try {
            var all = new ArrayList<Expected>();
            for (String line : Files.readAllLines(sheet, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\t");
                if (parts.length != 3) {
                    throw new IllegalArgumentException("expected question, document and section with tabs between them: " + line);
                }
                all.add(new Expected(parts[0].strip(), parts[1].strip(), parts[2].strip()));
            }
            return all;
        }
        catch (IOException failed) {
            throw new UncheckedIOException("cannot read the questions in " + sheet.toAbsolutePath(), failed);
        }
    }
}
