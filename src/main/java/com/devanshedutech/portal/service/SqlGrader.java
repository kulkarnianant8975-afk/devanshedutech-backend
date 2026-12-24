package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Decides whether a student's SQL gives the same answer as the reference. Free of the database.
 *
 * <p>The two queries are never compared as text: both are run, and their results are compared.
 * So any query that returns the right rows is right, however it is written.</p>
 *
 * <ul>
 *   <li>Rows are compared as a multiset: a duplicate row must appear the same number of times.</li>
 *   <li>Row order is checked only when the question says the order matters.</li>
 *   <li>NULL equals NULL and is different from an empty string.</li>
 *   <li>Numbers are compared as numbers, rounded to the question's scale (6 places if not set),
 *       so 10, 10.0 and 10.000 agree and an integer column may be answered with a numeric one.</li>
 *   <li>Column names are checked only when the question asks; column order and count always are.</li>
 *   <li>If either result had more rows than could be fetched, nothing is decided automatically.</li>
 * </ul>
 */
public final class SqlGrader {

    private static final Set<String> NUMERIC_TYPES = Set.of("smallint", "integer", "bigint", "numeric", "real",
            "double precision", "decimal", "money");

    private SqlGrader() {}

    /** @param outcome MATCH, DIFFERENT, ERROR or UNDECIDED */
    public record Verdict(String outcome, String reason) {

        public boolean match() { return "MATCH".equals(outcome); }
    }

    public static Verdict compare(Runner.SqlResult student, Runner.SqlResult reference, Paper.SqlKey key) {
        if (reference == null || !reference.ok()) {
            return new Verdict("UNDECIDED", "The reference query did not run, so this needs a person.");
        }
        if (student == null) return new Verdict("UNDECIDED", "The query was not run.");
        if (!student.ok()) {
            return new Verdict("ERROR", student.error() == null ? "The query failed." : student.error().message());
        }
        // A write exercise is judged on the state it leaves, read back by the check query.
        if (reference.state() != null || student.state() != null) {
            if (student.state() == null || reference.state() == null) return new Verdict("UNDECIDED", "The resulting tables could not be read.");
            return compareRows(student.state(), reference.state(), key);
        }
        return compareRows(student, reference, key);
    }

    private static Verdict compareRows(Runner.SqlResult s, Runner.SqlResult r, Paper.SqlKey key) {
        if (!s.ok()) return new Verdict("ERROR", s.error() == null ? "The check failed." : s.error().message());
        if (!r.ok()) return new Verdict("UNDECIDED", "The reference state could not be read.");
        if (Boolean.TRUE.equals(s.truncated()) || Boolean.TRUE.equals(r.truncated())) {
            return new Verdict("UNDECIDED", "The result is too large to compare automatically.");
        }
        List<Runner.SqlColumn> sc = s.columns() == null ? List.of() : s.columns();
        List<Runner.SqlColumn> rc = r.columns() == null ? List.of() : r.columns();
        if (sc.size() != rc.size()) {
            return new Verdict("DIFFERENT", "Expected " + rc.size() + " column" + (rc.size() == 1 ? "" : "s") + ", got " + sc.size() + ".");
        }
        if (key != null && Boolean.TRUE.equals(key.checkColumnNames())) {
            for (int i = 0; i < rc.size(); i++) {
                if (!rc.get(i).name().equalsIgnoreCase(sc.get(i).name())) {
                    return new Verdict("DIFFERENT", "Column " + (i + 1) + " should be named " + rc.get(i).name() + ".");
                }
            }
        }
        int scale = key == null || key.numericScale() == null ? 6 : key.numericScale();
        List<List<String>> a = normalise(s, sc, rc, scale), b = normalise(r, rc, sc, scale);
        if (a.size() != b.size()) {
            return new Verdict("DIFFERENT", "Expected " + b.size() + " row" + (b.size() == 1 ? "" : "s") + ", got " + a.size() + ".");
        }
        if (key != null && Boolean.TRUE.equals(key.orderMatters())) {
            for (int i = 0; i < a.size(); i++) {
                if (!a.get(i).equals(b.get(i))) return new Verdict("DIFFERENT", "Row " + (i + 1) + " is not what was expected. The order of rows matters here.");
            }
            return new Verdict("MATCH", null);
        }
        Map<List<String>, Integer> counts = new HashMap<>();
        for (List<String> row : b) counts.merge(row, 1, Integer::sum);
        for (List<String> row : a) {
            Integer left = counts.get(row);
            if (left == null || left == 0) return new Verdict("DIFFERENT", "The rows are not the ones expected.");
            counts.put(row, left - 1);
        }
        return new Verdict("MATCH", null);
    }

    /** A column is numeric for comparison when either side says it is, so int and numeric can agree. */
    private static List<List<String>> normalise(Runner.SqlResult result, List<Runner.SqlColumn> own,
                                                List<Runner.SqlColumn> other, int scale) {
        List<List<String>> out = new ArrayList<>();
        if (result.rows() == null) return out;
        for (List<String> row : result.rows()) {
            List<String> clean = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                String v = row.get(i);
                boolean numeric = i < own.size() && (isNumeric(own.get(i).type()) || (i < other.size() && isNumeric(other.get(i).type())));
                clean.add(v == null ? null : numeric ? number(v, scale) : "s:" + v);
            }
            out.add(clean);
        }
        return out;
    }

    private static boolean isNumeric(String type) {
        if (type == null) return false;
        String t = type.toLowerCase(Locale.ROOT).replaceAll("\\(.*\\)", "").trim();
        return NUMERIC_TYPES.contains(t);
    }

    private static String number(String raw, int scale) {
        try {
            BigDecimal d = new BigDecimal(raw.trim()).setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros();
            return "n:" + (d.signum() == 0 ? "0" : d.toPlainString());
        } catch (NumberFormatException e) {
            return "s:" + raw;   // NaN, Infinity
        }
    }
}
