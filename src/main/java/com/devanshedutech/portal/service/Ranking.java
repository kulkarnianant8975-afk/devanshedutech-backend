package com.devanshedutech.portal.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ranking rules, free of the database.
 *
 * <ul>
 *   <li>Equal scores share a rank and the next rank is skipped: 1, 2, 2, 4.</li>
 *   <li>Percentile = 100 × (people who scored strictly lower) ÷ (eligible people), to one
 *       decimal. The top scorer of ten is on the 90th percentile; of one, the 0th.</li>
 *   <li>A series score is the weighted average of a student's percentages over the series'
 *       tests that are both required and closed. A missed test counts as 0. An exempted test
 *       is left out of that student's average altogether. A student with nothing left to
 *       average is not ranked.</li>
 *   <li>While any required test is still open the series ranking is provisional.</li>
 * </ul>
 */
public final class Ranking {

    private Ranking() {}

    public record Entry(String userId, double score) {}

    public record Placed(String userId, double score, int rank, double percentile, int participants) {}

    public record TestRef(String testId, double weight, boolean required, boolean closed) {}

    public record SeriesRow(String userId, double percent, int counted, int missed, int exempt) {}

    public record SeriesResult(List<Placed> placed, Map<String, SeriesRow> rows, List<String> unranked,
                               boolean provisional, int testsCounted) {}

    public static List<Placed> rank(List<Entry> entries) {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingDouble((Entry e) -> Scoring.round(e.score())).reversed()
                .thenComparing(Entry::userId));
        int n = sorted.size();
        List<Placed> out = new ArrayList<>(n);
        int rank = 0;
        double previous = Double.NaN;
        for (int i = 0; i < n; i++) {
            double score = Scoring.round(sorted.get(i).score());
            if (i == 0 || score != previous) rank = i + 1;
            previous = score;
            // Everyone after the last holder of this score scored strictly lower.
            int lower = 0;
            for (int j = n - 1; j > i && Scoring.round(sorted.get(j).score()) < score; j--) lower++;
            double percentile = n == 0 ? 0 : Math.round(1000.0 * lower / n) / 10.0;
            out.add(new Placed(sorted.get(i).userId(), score, rank, percentile, n));
        }
        return out;
    }

    /**
     * @param percents   test id → student id → percentage in that test, for ranked attempts only
     * @param exemptions test id → students excused from it
     */
    public static SeriesResult series(List<TestRef> tests, Set<String> students,
                                      Map<String, Map<String, Double>> percents,
                                      Map<String, Set<String>> exemptions) {
        return series(tests, students, percents, exemptions, Map.of());
    }

    /**
     * @param notFor test id → students the test was never set for (it belongs to another batch).
     *               For them it is not a miss and not an exemption: it simply is not theirs.
     */
    public static SeriesResult series(List<TestRef> tests, Set<String> students,
                                      Map<String, Map<String, Double>> percents,
                                      Map<String, Set<String>> exemptions,
                                      Map<String, Set<String>> notFor) {
        List<TestRef> counted = tests.stream().filter(t -> t.required() && t.closed()).toList();
        boolean provisional = tests.stream().anyMatch(t -> t.required() && !t.closed());

        Map<String, SeriesRow> rows = new java.util.LinkedHashMap<>();
        List<Entry> entries = new ArrayList<>();
        List<String> unranked = new ArrayList<>();
        for (String student : students.stream().sorted().toList()) {
            double weightSum = 0, weighted = 0;
            int taken = 0, missed = 0, exempt = 0;
            for (TestRef t : counted) {
                if (notFor.getOrDefault(t.testId(), Set.of()).contains(student)) continue;
                if (exemptions.getOrDefault(t.testId(), Set.of()).contains(student)) {
                    exempt++;
                    continue;
                }
                Double pct = percents.getOrDefault(t.testId(), Map.of()).get(student);
                if (pct == null) missed++;
                weightSum += t.weight();
                weighted += t.weight() * (pct == null ? 0 : pct);
                taken++;
            }
            if (weightSum <= 0) {
                unranked.add(student);
                continue;
            }
            double percent = Scoring.round(weighted / weightSum);
            rows.put(student, new SeriesRow(student, percent, taken, missed, exempt));
            entries.add(new Entry(student, percent));
        }
        return new SeriesResult(rank(entries), rows, unranked, provisional, counted.size());
    }
}
