package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The scoring policy, in one place and free of the database so every rule can be tested with
 * plain values.
 *
 * <ul>
 *   <li>A blank answer scores 0 and is never penalised.</li>
 *   <li>Single choice: full marks if right, minus the negative mark if wrong.</li>
 *   <li>Multiple choice, {@code NONE} (the default): full marks only for exactly the right set,
 *       otherwise minus the negative mark.</li>
 *   <li>Multiple choice, {@code PROPORTIONAL}: marks × (right picks − wrong picks) ÷ number of
 *       right options. If that is zero or less, the negative mark applies.</li>
 *   <li>Numeric: right when within the tolerance of the key, inclusive.</li>
 *   <li>Output prediction: compared line by line, ignoring trailing spaces and line-ending
 *       style; case matters unless the key says otherwise. Wrong takes the negative mark.</li>
 *   <li>Short answer: matched against the accepted answers ignoring case and extra spaces. A
 *       non-match scores 0 with no penalty, because wording can differ; with no accepted
 *       answers on file it waits for a person.</li>
 *   <li>Debugging, case study and manual questions always wait for a person.</li>
 *   <li>Marks are rounded half-up to two decimals. A total below zero becomes zero unless the
 *       test turns that off.</li>
 * </ul>
 */
public final class Scoring {

    public static final String AUTO = "AUTO";
    public static final String NEEDS_REVIEW = "NEEDS_REVIEW";
    public static final String REVIEWED = "REVIEWED";

    private Scoring() {}

    /** The outcome for one question. {@code correct} is null while a person still has to decide. */
    public record Mark(double awarded, double max, String grading, Boolean correct, boolean attempted) {}

    public record Total(double score, double max, double percent, Boolean passed, boolean pendingReview) {}

    public static Mark mark(Paper.FrozenQuestion q, Paper.Key key, Paper.Response response) {
        double max = q.marks();
        if (response == null || response.isBlank()) {
            return new Mark(0, max, AUTO, false, false);
        }
        if (Kinds.MANUAL_TYPES.contains(q.type())) {
            return new Mark(0, max, NEEDS_REVIEW, null, true);
        }
        // An automatic type with no key on file is a set-up fault, not the student's: a person
        // decides, and nobody is handed a zero for it.
        if (key == null) {
            return new Mark(0, max, NEEDS_REVIEW, null, true);
        }
        double wrong = -Math.abs(q.negative());
        switch (q.type()) {
            case "SINGLE_CHOICE": {
                List<String> picked = response.selected() == null ? List.of() : response.selected();
                boolean right = picked.size() == 1 && key.correct() != null && key.correct().size() == 1
                        && key.correct().get(0).equals(picked.get(0));
                return new Mark(round(right ? max : wrong), max, AUTO, right, true);
            }
            case "MULTIPLE_CHOICE": {
                Set<String> correct = key.correct() == null ? Set.of() : new HashSet<>(key.correct());
                Set<String> picked = response.selected() == null ? Set.of() : new HashSet<>(response.selected());
                long hits = picked.stream().filter(correct::contains).count();
                long misses = picked.size() - hits;
                boolean exact = !correct.isEmpty() && hits == correct.size() && misses == 0;
                if (exact) return new Mark(round(max), max, AUTO, true, true);
                if ("PROPORTIONAL".equalsIgnoreCase(q.partial()) && !correct.isEmpty()) {
                    double fraction = (double) (hits - misses) / correct.size();
                    if (fraction > 0) return new Mark(round(max * fraction), max, AUTO, false, true);
                }
                return new Mark(round(wrong), max, AUTO, false, true);
            }
            case "NUMERIC": {
                Double given = parseNumber(response.value());
                if (key.value() == null) return new Mark(0, max, NEEDS_REVIEW, null, true);
                double tolerance = key.tolerance() == null ? 0 : Math.abs(key.tolerance());
                boolean right = given != null && Math.abs(given - key.value()) <= tolerance + 1e-9;
                return new Mark(round(right ? max : wrong), max, AUTO, right, true);
            }
            case "OUTPUT_PREDICTION": {
                if (key.accepted() == null || key.accepted().isEmpty()) return new Mark(0, max, NEEDS_REVIEW, null, true);
                boolean caseSensitive = key.caseSensitive() == null || key.caseSensitive();
                String given = normaliseOutput(response.text(), caseSensitive);
                boolean right = key.accepted().stream().anyMatch(a -> normaliseOutput(a, caseSensitive).equals(given));
                return new Mark(round(right ? max : wrong), max, AUTO, right, true);
            }
            case "SHORT_ANSWER": {
                if (key.accepted() == null || key.accepted().isEmpty()) return new Mark(0, max, NEEDS_REVIEW, null, true);
                boolean caseSensitive = key.caseSensitive() != null && key.caseSensitive();
                String given = normaliseText(response.text(), caseSensitive);
                boolean right = key.accepted().stream().anyMatch(a -> normaliseText(a, caseSensitive).equals(given));
                return new Mark(round(right ? max : 0), max, AUTO, right, true);
            }
            default:
                return new Mark(0, max, NEEDS_REVIEW, null, true);
        }
    }

    /** Adds question marks up into a result. Pass/fail is undecided while anything awaits review. */
    public static Total total(Collection<Mark> marks, double passPercent, boolean floorAtZero) {
        double score = 0, max = 0;
        boolean pending = false;
        for (Mark m : marks) {
            score += m.awarded();
            max += m.max();
            pending |= NEEDS_REVIEW.equals(m.grading());
        }
        score = round(score);
        if (floorAtZero && score < 0) score = 0;
        max = round(max);
        double percent = max <= 0 ? 0 : round(score * 100.0 / max);
        Boolean passed = pending ? null : percent >= passPercent;
        return new Total(score, max, percent, passed, pending);
    }

    /**
     * The marks that count in a "solve any N" section: the N best, so solving a fourth problem
     * can only help. With {@code best} 0 every mark counts. Marks still waiting (queued, or for
     * a person to check) stay in, so the result is not called final early.
     */
    public static List<Mark> counted(List<Mark> section, int best) {
        if (best <= 0 || best >= section.size()) return section;
        List<Mark> sorted = new java.util.ArrayList<>(section);
        sorted.sort((a, b) -> Double.compare(b.awarded(), a.awarded()));
        List<Mark> out = new java.util.ArrayList<>(sorted.subList(0, best));
        for (Mark m : sorted.subList(best, sorted.size())) {
            // Left out of the total, but its "not finished yet" state still has to be seen.
            if (NEEDS_REVIEW.equals(m.grading()) || Kinds.GRADING_QUEUED.equals(m.grading())) out.add(new Mark(0, 0, m.grading(), null, m.attempted()));
        }
        return out;
    }

    public static double round(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    static Double parseNumber(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replace(",", "").replace(" ", "");
        if (cleaned.isEmpty()) return null;
        try {
            double v = Double.parseDouble(cleaned);
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String normaliseText(String raw, boolean caseSensitive) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        return caseSensitive ? s : s.toLowerCase(Locale.ROOT);
    }

    static String normaliseOutput(String raw, boolean caseSensitive) {
        if (raw == null) return "";
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (String line : lines) out.append(line.replaceAll("\\s+$", "")).append('\n');
        String s = out.toString().strip();
        return caseSensitive ? s : s.toLowerCase(Locale.ROOT);
    }
}
