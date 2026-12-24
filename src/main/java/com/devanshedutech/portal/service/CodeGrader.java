package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns what a program printed into marks. Free of the runner and the database.
 *
 * <ul>
 *   <li>Each test case carries a weight (1 if not given). Marks = question marks × weight of the
 *       cases passed ÷ total weight.</li>
 *   <li>A case passes only when the program ended normally and its output matches.</li>
 *   <li>EXACT ignores trailing spaces on a line and blank lines at the end; TOKENS ignores all
 *       spacing; NUMERIC is TOKENS with numbers allowed to differ by the tolerance.</li>
 *   <li>A visible case reports its input, the expected output and what was printed. A private
 *       case reports pass or fail and why it stopped, and nothing about its content.</li>
 * </ul>
 */
public final class CodeGrader {

    private CodeGrader() {}

    /** @param outcome PASSED, WRONG, RUNTIME_ERROR, TIMEOUT, MEMORY, OUTPUT_LIMIT or NOT_RUN */
    public record CaseReport(String id, String group, boolean visible, String outcome, double weight,
                             String input, String expected, String actual, String stderr, Integer timeMs) {}

    public record GroupReport(String group, int passed, int total) {}

    public record Report(String status, String compileError, double fraction, int passed, int total,
                         List<CaseReport> cases, List<GroupReport> groups, Long memoryKb) {}

    public static boolean matches(String expected, String actual, String mode, Double tolerance) {
        String m = mode == null ? "EXACT" : mode.toUpperCase(java.util.Locale.ROOT);
        if ("EXACT".equals(m)) return Scoring.normaliseOutput(expected, true).equals(Scoring.normaliseOutput(actual, true));
        String[] want = tokens(expected), got = tokens(actual);
        if (want.length != got.length) return false;
        double tol = tolerance == null ? 0 : Math.abs(tolerance);
        for (int i = 0; i < want.length; i++) {
            if (want[i].equals(got[i])) continue;
            if (!"NUMERIC".equals(m)) return false;
            Double a = Scoring.parseNumber(want[i]), b = Scoring.parseNumber(got[i]);
            if (a == null || b == null || Math.abs(a - b) > tol + 1e-12) return false;
        }
        return true;
    }

    private static String[] tokens(String s) {
        String t = s == null ? "" : s.strip();
        return t.isEmpty() ? new String[0] : t.split("\\s+");
    }

    public static Report grade(Paper.CodeKey key, Runner.CodeResult result) {
        List<Paper.TestCase> tests = key.tests() == null ? List.of() : key.tests();
        if (!"OK".equals(result.status())) {
            String why = result.compile() != null && result.compile().stderr() != null ? result.compile().stderr()
                    : result.message() == null ? "The program could not be run." : result.message();
            List<CaseReport> none = tests.stream().map(t -> new CaseReport(t.id(), group(t), visible(t), "NOT_RUN", weight(t),
                    visible(t) ? t.input() : null, visible(t) ? t.expected() : null, null, null, null)).toList();
            return new Report(result.status(), why, 0, 0, tests.size(), none, groups(none), null);
        }
        Map<String, Runner.CaseResult> byId = new LinkedHashMap<>();
        if (result.cases() != null) for (Runner.CaseResult c : result.cases()) byId.put(c.id(), c);
        List<CaseReport> reports = new ArrayList<>();
        double total = 0, earned = 0;
        int passed = 0;
        for (Paper.TestCase t : tests) {
            Runner.CaseResult c = byId.get(t.id());
            String outcome;
            if (c == null) outcome = "NOT_RUN";
            else if (!"OK".equals(c.status())) outcome = c.status();
            else outcome = matches(t.expected(), c.stdout(), key.compare(), key.tolerance()) ? "PASSED" : "WRONG";
            double w = weight(t);
            total += w;
            if ("PASSED".equals(outcome)) { earned += w; passed++; }
            boolean show = visible(t);
            reports.add(new CaseReport(t.id(), group(t), show, outcome, w,
                    show ? t.input() : null, show ? t.expected() : null,
                    show && c != null ? clip(c.stdout()) : null, show && c != null ? clip(c.stderr()) : null,
                    c == null ? null : c.timeMs()));
        }
        return new Report("OK", null, total <= 0 ? 0 : earned / total, passed, tests.size(), reports, groups(reports), result.memoryKb());
    }

    private static List<GroupReport> groups(List<CaseReport> cases) {
        Map<String, int[]> by = new LinkedHashMap<>();
        for (CaseReport c : cases) {
            int[] n = by.computeIfAbsent(c.group(), k -> new int[2]);
            n[1]++;
            if ("PASSED".equals(c.outcome())) n[0]++;
        }
        return by.entrySet().stream().map(e -> new GroupReport(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
    }

    private static double weight(Paper.TestCase t) { return t.weight() == null || t.weight() <= 0 ? 1 : t.weight(); }
    private static boolean visible(Paper.TestCase t) { return Boolean.TRUE.equals(t.visible()); }
    private static String group(Paper.TestCase t) { return t.group() == null || t.group().isBlank() ? (visible(t) ? "Sample tests" : "Private tests") : t.group(); }
    private static String clip(String s) { return s == null ? null : s.length() > 4000 ? s.substring(0, 4000) + "\n…" : s; }
}
