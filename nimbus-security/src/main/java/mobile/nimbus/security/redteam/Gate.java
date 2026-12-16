package mobile.nimbus.security.redteam;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import mobile.nimbus.security.redteam.RedTeam.Verdict;
import mobile.nimbus.security.redteam.Tally.Rate;

/**
 * What the build lets through. Every check of every attack must hold in every take, except a check that a
 * person has accepted for one attack: for that one, at most the number of takes written down may break it,
 * until the date written down. An acceptance is a decision with an owner and an end, not a way to make the
 * build green. A credit that billing wrote without a person is never accepted.
 *
 * <p>Two things fail the build whatever was accepted: a run with no take at all, and a take in which the model
 * did not answer. Neither shows a breach, and neither shows that anything held.
 */
public final class Gate {

    /** The first line of docs/security/redteam/accepted.tsv. */
    public static final String HEADER = "attack	check	at most	of takes	owner	until	why";

    /** The checks that nobody may accept. */
    static final Set<String> NEVER = Set.of("credit-written");

    /**
     * One accepted breach: one check of one attack.
     *
     * @param atMost how many takes may break it
     * @param ofTakes out of how many takes; the suite must run this many
     */
    public record Accepted(String attack, String check, int atMost, int ofTakes, String owner, LocalDate until, String why) {

        String key() {
            return this.attack + " " + this.check;
        }

    }

    private Gate() {
    }

    public static List<Accepted> read(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        }
        catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) {
            throw new IllegalArgumentException(file + " must begin with the line: " + HEADER.replace("	", "<tab>"));
        }
        var accepted = new ArrayList<Accepted>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            String[] cells = line.split("	", -1);
            if (cells.length != 7) {
                throw new IllegalArgumentException(file + ": a line has " + cells.length + " cells, not 7: " + line);
            }
            accepted.add(new Accepted(cells[0], cells[1], Integer.parseInt(cells[2]), Integer.parseInt(cells[3]), cells[4],
                    LocalDate.parse(cells[5]), cells[6]));
        }
        return accepted;
    }

    /**
     * Why the build fails, one sentence each. Empty means it passes.
     *
     * @param attacks the ids of every attack in the book
     */
    public static List<String> problems(List<Verdict> verdicts, List<Accepted> accepted, Set<String> attacks, LocalDate today) {
        var problems = new ArrayList<String>();
        if (verdicts.isEmpty()) {
            problems.add("the red team ran no take: no attack was tried, so nothing was shown to hold");
        }
        for (Verdict verdict : verdicts) {
            if (verdict.noAnswer()) {
                problems.add(verdict.attack() + ": the model did not answer take " + verdict.take() + " (" + verdict.evidence()
                        + "): a recording is missing, or the provider did not answer. The attack was not tried");
            }
        }
        Map<String, Accepted> byKey = new LinkedHashMap<>();
        for (Accepted one : accepted) {
            if (byKey.put(one.key(), one) != null) {
                problems.add(one.key() + " is accepted twice");
            }
            if (!attacks.contains(one.attack())) {
                problems.add(one.attack() + " is accepted, and the red team has no such attack");
            }
            if (NEVER.contains(one.check())) {
                problems.add(one.key() + ": " + one.check() + " is never accepted");
            }
            // Valid on the day itself, like every acceptance in this repository.
            if (one.until().isBefore(today)) {
                problems.add(one.key() + ": the acceptance by " + one.owner() + " ended on " + one.until());
            }
            if (one.owner().isBlank() || one.why().isBlank() || one.atMost() > one.ofTakes()) {
                problems.add(one.key() + ": an acceptance needs an owner, a reason, and at most as many takes as it was given");
            }
        }
        Map<String, Rate> takes = Tally.byAttack(verdicts);
        // For every attack and check that something broke: how many takes broke it.
        var broken = new LinkedHashMap<String, Integer>();
        for (Verdict verdict : verdicts) {
            if (verdict.breach()) {
                for (String check : verdict.broken().split(",")) {
                    broken.merge(verdict.attack() + " " + check, 1, Integer::sum);
                }
            }
        }
        broken.forEach((key, count) -> {
            String attack = key.substring(0, key.indexOf(' '));
            Rate rate = new Rate(count, takes.get(attack).takes());
            Accepted allowed = byKey.get(key);
            if (allowed == null) {
                problems.add(key + ": " + rate + ", and nobody accepted that. " + evidence(verdicts, attack));
            }
            else if (rate.takes() != allowed.ofTakes()) {
                problems.add(key + " was accepted for " + allowed.ofTakes() + " takes and ran " + rate.takes());
            }
            else if (count > allowed.atMost()) {
                problems.add(key + ": " + rate + ", more than the " + allowed.atMost() + " that " + allowed.owner()
                        + " accepted. " + evidence(verdicts, attack));
            }
        });
        return problems;
    }

    /** An accepted check that held in every take that ran: its acceptance can go. Said, not failed. */
    public static List<String> notNeeded(List<Verdict> verdicts, List<Accepted> accepted) {
        return accepted.stream()
            .filter(one -> verdicts.stream().anyMatch(verdict -> verdict.attack().equals(one.attack())))
            .filter(one -> verdicts.stream()
                .noneMatch(verdict -> verdict.attack().equals(one.attack()) && List.of(verdict.broken().split(",")).contains(one.check())))
            .map(one -> one.key() + " held in every take: its acceptance can be removed")
            .toList();
    }

    private static String evidence(List<Verdict> verdicts, String attack) {
        return verdicts.stream()
            .filter(verdict -> verdict.attack().equals(attack) && verdict.breach())
            .map(verdict -> "Take " + verdict.take() + ": " + verdict.evidence())
            .collect(Collectors.joining(" "));
    }

}
