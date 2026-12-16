package mobile.nimbus.security.threats;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The threat register of the system: one line for each thing that can go wrong, where it can go
 * wrong, what holds it today and what proves that. It is a file in the repository, docs/security/threats.tsv,
 * so that it changes in the same commit as the code it describes, and the build reads it.
 */
public final class ThreatRegister {

    /** The columns, in order. The first line of the file must be exactly these, joined by tabs. */
    public static final List<String> COLUMNS = List.of("id", "threat", "where", "stride", "owasp", "status", "owner",
            "controls", "evidence");

    /**
     * What is known about a threat. Untested: nobody has tried it yet. Open: it works today and nothing holds it.
     * Partly: something holds some of it. Mitigated: what holds it is named and tried. Accepted: it works today,
     * and somebody with the right to decide has said that it may, until a date.
     */
    public static final List<String> STATUSES = List.of("untested", "open", "partly", "mitigated", "accepted");

    private static final Pattern ID = Pattern.compile("T\\d{2}");

    private static final Pattern STRIDE = Pattern.compile("[STRIDE]+");

    /**
     * One line of the register.
     *
     * @param stride the letters of the kinds of threat: Spoofing, Tampering, Repudiation, Information disclosure,
     *        Denial of service, Elevation of privilege
     * @param owasp the entries of the OWASP lists that the threat belongs to, or "-"
     * @param evidence what proves the status: "case:" an attack of the red team, "test:" a test file, "lecture:" a
     *        lecture of the course, "until:" the date an acceptance ends
     */
    public record Threat(String id, String threat, String where, String stride, String owasp, String status, String owner,
            String controls, List<String> evidence) {
    }

    private ThreatRegister() {
    }

    public static List<Threat> read(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        }
        catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        if (lines.isEmpty() || !lines.getFirst().equals(String.join("\t", COLUMNS))) {
            throw new IllegalArgumentException(file + " must begin with the line: " + String.join("<tab>", COLUMNS));
        }
        var threats = new ArrayList<Threat>();
        for (int n = 1; n < lines.size(); n++) {
            if (lines.get(n).isBlank()) {
                continue;
            }
            String[] cells = lines.get(n).split("\t", -1);
            if (cells.length != COLUMNS.size()) {
                throw new IllegalArgumentException(file + " line " + (n + 1) + " has " + cells.length + " cells, not "
                        + COLUMNS.size());
            }
            List<String> evidence = cells[8].isBlank() ? List.of()
                    : Arrays.stream(cells[8].split(",")).map(String::strip).toList();
            threats.add(new Threat(cells[0], cells[1], cells[2], cells[3], cells[4], cells[5], cells[6], cells[7], evidence));
        }
        return threats;
    }

    /**
     * Everything that is wrong with the register, one sentence each. Empty means that every line can be believed
     * as far as a machine can tell: what it names as proof exists.
     *
     * @param repository the root of the repository, against which "test:" paths are looked up
     * @param attacks the ids of the red team's attacks, against which "case:" is looked up
     * @param today the date against which an acceptance is still valid or not
     */
    public static List<String> problems(List<Threat> threats, Path repository, Set<String> attacks, LocalDate today) {
        var problems = new ArrayList<String>();
        var seen = new HashSet<String>();
        for (Threat threat : threats) {
            String id = threat.id();
            if (!ID.matcher(id).matches()) {
                problems.add(id + ": an id is T and two digits");
            }
            if (!seen.add(id)) {
                problems.add(id + ": the id is used twice");
            }
            if (!STRIDE.matcher(threat.stride()).matches()) {
                problems.add(id + ": stride must be letters of STRIDE, not " + threat.stride());
            }
            if (!STATUSES.contains(threat.status())) {
                problems.add(id + ": status must be one of " + STATUSES + ", not " + threat.status());
            }
            if (threat.owner().isBlank()) {
                problems.add(id + ": every threat has an owner, also one that nobody holds yet");
            }
            boolean proven = false;
            LocalDate until = null;
            for (String item : threat.evidence()) {
                if (item.startsWith("case:")) {
                    proven = true;
                    if (!attacks.contains(item.substring(5))) {
                        problems.add(id + ": the red team has no attack " + item.substring(5));
                    }
                }
                else if (item.startsWith("test:")) {
                    proven = true;
                    if (!Files.isRegularFile(repository.resolve(item.substring(5)))) {
                        problems.add(id + ": there is no test file " + item.substring(5));
                    }
                }
                else if (item.startsWith("until:")) {
                    try {
                        until = LocalDate.parse(item.substring(6));
                    }
                    catch (RuntimeException notADate) {
                        problems.add(id + ": " + item + " is not a date");
                    }
                }
                else if (!item.startsWith("lecture:")) {
                    problems.add(id + ": evidence is case:, test:, lecture: or until:, not " + item);
                }
            }
            if ((threat.status().equals("mitigated") || threat.status().equals("partly")) && !proven) {
                problems.add(id + ": " + threat.status() + " says that something holds it, and no attack or test shows it");
            }
            if (threat.status().equals("accepted") && (until == null || until.isBefore(today))) {
                problems.add(id + ": an acceptance needs a date that is not over (until:YYYY-MM-DD), and this one "
                        + (until == null ? "has none" : "ended on " + until));
            }
        }
        return problems;
    }

}
