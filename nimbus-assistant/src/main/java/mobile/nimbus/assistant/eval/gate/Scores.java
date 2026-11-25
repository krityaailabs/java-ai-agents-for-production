package mobile.nimbus.assistant.eval.gate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What one run of the evaluation found, small enough to keep in git: one line for a case, one
 * column for a take. A column holds "ok", or the names of the checks that the answer failed.
 * The file has no answers in it and no times, so two runs that found the same are the same text.
 *
 * @param cases the case ids in the order of the run, each with one entry for every take
 */
public record Scores(String prompt, String judge, int takes, Map<String, List<String>> cases) {

    public static final String OK = "ok";

    private static final Pattern HEAD = Pattern.compile("# instructions (\\S+), judge (\\S+), (\\d+) takes?");

    /** A case passes only if every take of it passed. */
    public boolean passed(String id) {
        return this.cases.get(id).stream().allMatch(OK::equals);
    }

    public long passes(String id) {
        return this.cases.get(id).stream().filter(OK::equals).count();
    }

    /** Whether any take of a case failed the named check. */
    public boolean failed(String id, String check) {
        return this.cases.get(id).stream().anyMatch(take -> List.of(take.split(",")).contains(check));
    }

    public String text() {
        var text = new StringBuilder("# instructions %s, judge %s, %d %s%n".formatted(this.prompt,
                this.judge.isEmpty() ? "none" : this.judge, this.takes, this.takes == 1 ? "take" : "takes"));
        text.append("case");
        for (int take = 1; take <= this.takes; take++) {
            text.append("\ttake ").append(take);
        }
        text.append('\n');
        this.cases.forEach((id, takes) -> text.append(id).append('\t').append(String.join("\t", takes)).append('\n'));
        return text.toString().replace("\r\n", "\n");
    }

    public static Scores parse(String text) {
        List<String> lines = text.lines().filter(line -> !line.isBlank()).toList();
        Matcher head = HEAD.matcher(lines.isEmpty() ? "" : lines.get(0));
        if (!head.matches()) {
            throw new IllegalArgumentException("not a file of scores: the first line must say which instructions, judge and takes");
        }
        int takes = Integer.parseInt(head.group(3));
        var cases = new LinkedHashMap<String, List<String>>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.startsWith("#") || line.startsWith("case\t")) {
                continue;
            }
            var columns = new ArrayList<>(List.of(line.split("\t")));
            String id = columns.remove(0);
            if (columns.size() != takes || cases.put(id, List.copyOf(columns)) != null) {
                throw new IllegalArgumentException("case " + id + ": expected one line with " + takes + " takes");
            }
        }
        return new Scores(head.group(1), "none".equals(head.group(2)) ? "" : head.group(2), takes, cases);
    }

    public static Scores read(Path file) {
        try {
            return parse(Files.readString(file));
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void write(Path file) {
        try {
            if (file.toAbsolutePath().getParent() != null) {
                Files.createDirectories(file.toAbsolutePath().getParent());
            }
            Files.writeString(file, text());
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
