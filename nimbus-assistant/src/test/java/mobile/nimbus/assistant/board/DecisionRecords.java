package mobile.nimbus.assistant.board;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The decision records in {@code docs/decisions}, read as data. A record is a Markdown file with
 * a few fields at the top, five parts, and a list of what holds it.
 */
record DecisionRecords(Path folder, List<DecisionRecords.Record> all) {

    /** The fields every record has, in this order, before its first part. */
    static final List<String> FIELDS = List.of("Status", "Decided", "Owner", "Look again by", "Supersedes");

    /** The parts every record has, in this order. */
    static final List<String> PARTS = List.of("The question", "What we chose", "What it costs", "What would change it", "Held by");

    static final Pattern FILE = Pattern.compile("(\\d{4})-[a-z0-9-]+\\.md");

    static final Pattern STATUS = Pattern.compile("proposed|accepted|withdrawn|superseded by \\d{4}");

    /**
     * One thing that holds a record: a test (a file and a method in it), or a person who looks.
     *
     * @param kind "test" or "person"
     * @param what for a test, the file and the method as {@code path#method}; for a person, who looks and when
     */
    record Holder(String kind, String what) {

        Path file(Path root) {
            return root.resolve(this.what.substring(0, this.what.indexOf('#')));
        }

        String method() {
            return this.what.substring(this.what.indexOf('#') + 1);
        }

    }

    /**
     * @param number the four digits at the start of the file name
     * @param title the first line, without its number
     * @param fields the fields at the top, by name, as written
     * @param parts the names of the parts, in the order they appear
     * @param holders what is listed under "Held by"
     * @param problems what is wrong with the form of this record, in words; empty when nothing is
     */
    record Record(String file, String number, String title, Map<String, String> fields, List<String> parts,
            List<Holder> holders, List<String> problems) {

        String status() {
            return this.fields.getOrDefault("Status", "");
        }

        LocalDate lookAgainBy() {
            return LocalDate.parse(this.fields.get("Look again by"));
        }

    }

    static DecisionRecords in(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            List<Record> all = files.filter(file -> !file.getFileName().toString().equals("README.md"))
                .filter(file -> file.getFileName().toString().endsWith(".md"))
                .sorted()
                .map(DecisionRecords::read)
                .toList();
            return new DecisionRecords(folder, all);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static Record read(Path file) {
        String name = file.getFileName().toString();
        List<String> problems = new ArrayList<>();
        List<String> lines;
        try {
            lines = new ArrayList<>(Files.readAllLines(file));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        Matcher numbered = FILE.matcher(name);
        String number = numbered.matches() ? numbered.group(1) : "";
        if (number.isEmpty()) {
            problems.add("the file name is not four digits, a dash and words in small letters");
        }
        if (!lines.isEmpty() && lines.getFirst().startsWith("﻿")) {
            // A mark that some editors put at the start of a file. It is not a part of the title.
            lines.set(0, lines.getFirst().substring(1));
        }
        String title = "";
        if (lines.isEmpty() || !lines.getFirst().startsWith("# " + number + " ")) {
            problems.add("the first line is not '# " + number + " ' and the decision");
        }
        else {
            title = lines.getFirst().substring(number.length() + 3).strip();
        }
        Map<String, String> fields = new LinkedHashMap<>();
        List<String> parts = new ArrayList<>();
        List<Holder> holders = new ArrayList<>();
        String part = null;
        for (String line : lines.subList(Math.min(1, lines.size()), lines.size())) {
            if (line.startsWith("## ")) {
                part = line.substring(3).strip();
                if (parts.contains(part)) {
                    problems.add("the part '" + part + "' is written twice");
                }
                parts.add(part);
            }
            else if (part == null && line.contains(": ")) {
                String field = line.substring(0, line.indexOf(": "));
                if (fields.containsKey(field)) {
                    problems.add("the field '" + field + "' is written twice");
                }
                fields.put(field, line.substring(line.indexOf(": ") + 2).strip());
            }
            else if ("Held by".equals(part) && !line.isBlank()) {
                String item = line.strip().startsWith("- ") ? line.strip().substring(2).strip() : line.strip();
                if (item.startsWith("test: ") && item.contains("#")) {
                    holders.add(new Holder("test", item.substring(6).strip()));
                }
                else if (item.startsWith("person: ") && item.length() > 20) {
                    holders.add(new Holder("person", item.substring(8).strip()));
                }
                else {
                    problems.add("a line under 'Held by' is neither 'test: path#method' nor 'person: who, and when'");
                }
            }
        }
        if (!List.copyOf(fields.keySet()).equals(FIELDS)) {
            problems.add("the fields at the top are " + fields.keySet() + ", not " + FIELDS);
        }
        if (!parts.equals(PARTS)) {
            problems.add("the parts are " + parts + ", not " + PARTS);
        }
        String status = fields.getOrDefault("Status", "");
        if (!STATUS.matcher(status).matches()) {
            problems.add("the status '" + status + "' is not proposed, accepted, withdrawn or 'superseded by' a number");
        }
        for (String date : List.of("Decided", "Look again by")) {
            try {
                LocalDate.parse(fields.getOrDefault(date, ""));
            }
            catch (RuntimeException notADate) {
                problems.add("'" + date + "' is not a date written as 2026-12-31");
            }
        }
        if (fields.getOrDefault("Owner", "").isBlank()) {
            problems.add("nobody owns it");
        }
        if (holders.isEmpty()) {
            problems.add("nothing holds it: name a test, or a person who looks at it and when");
        }
        return new Record(name, number, title, fields, parts, holders, problems);
    }

}
