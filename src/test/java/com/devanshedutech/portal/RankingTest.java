package com.devanshedutech.portal;

import com.devanshedutech.portal.service.Ranking;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class RankingTest {

    private static Map<String, Integer> ranks(List<Ranking.Placed> placed) {
        return placed.stream().collect(Collectors.toMap(Ranking.Placed::userId, Ranking.Placed::rank));
    }

    @Test
    @DisplayName("equal scores share a rank and the next is skipped: 1, 2, 2, 4")
    void ties() {
        var placed = Ranking.rank(List.of(
                new Ranking.Entry("asha", 90), new Ranking.Entry("bala", 80),
                new Ranking.Entry("chitra", 80), new Ranking.Entry("dev", 70)));
        assertEquals(Map.of("asha", 1, "bala", 2, "chitra", 2, "dev", 4), ranks(placed));
        assertTrue(placed.stream().allMatch(p -> p.participants() == 4));
    }

    @Test
    @DisplayName("percentile is the share of people who scored strictly lower")
    void percentile() {
        var placed = Ranking.rank(List.of(
                new Ranking.Entry("asha", 90), new Ranking.Entry("bala", 80),
                new Ranking.Entry("chitra", 80), new Ranking.Entry("dev", 70)));
        var byUser = placed.stream().collect(Collectors.toMap(Ranking.Placed::userId, Ranking.Placed::percentile));
        assertEquals(75.0, byUser.get("asha"));
        assertEquals(25.0, byUser.get("bala"));
        assertEquals(25.0, byUser.get("chitra"));
        assertEquals(0.0, byUser.get("dev"));
        assertEquals(0.0, Ranking.rank(List.of(new Ranking.Entry("only", 55))).get(0).percentile());
    }

    @Test
    @DisplayName("scores that differ only past two decimals are a tie")
    void tiesAfterRounding() {
        var placed = Ranking.rank(List.of(new Ranking.Entry("a", 66.666), new Ranking.Entry("b", 66.67)));
        assertEquals(Map.of("a", 1, "b", 1), ranks(placed));
    }

    @Test
    @DisplayName("series: weighted average of closed required tests, a miss is zero, an exemption is left out")
    void series() {
        var tests = List.of(
                new Ranking.TestRef("t1", 1, true, true),
                new Ranking.TestRef("t2", 1, true, true),
                new Ranking.TestRef("practice", 1, false, true));
        var percents = Map.of(
                "t1", Map.of("asha", 80.0, "bala", 60.0, "chitra", 90.0),
                "t2", Map.of("asha", 60.0, "bala", 80.0),
                "practice", Map.of("dev", 100.0));
        var exemptions = Map.of("t2", Set.of("chitra"));
        var result = Ranking.series(tests, Set.of("asha", "bala", "chitra", "dev"), percents, exemptions);

        assertEquals(70.0, result.rows().get("asha").percent());
        assertEquals(70.0, result.rows().get("bala").percent());
        assertEquals(90.0, result.rows().get("chitra").percent(), "exempt from t2, so only t1 is averaged");
        assertEquals(1, result.rows().get("chitra").exempt());
        assertEquals(0.0, result.rows().get("dev").percent(), "missed both required tests; practice does not count");
        assertEquals(2, result.rows().get("dev").missed());
        assertEquals(Map.of("chitra", 1, "asha", 2, "bala", 2, "dev", 4), ranks(result.placed()));
        assertFalse(result.provisional());
        assertEquals(2, result.testsCounted());
    }

    @Test
    @DisplayName("series: weights change the average, an open required test makes it provisional")
    void weightsAndProvisional() {
        var tests = List.of(
                new Ranking.TestRef("quiz", 1, true, true),
                new Ranking.TestRef("final", 3, true, true),
                new Ranking.TestRef("next", 1, true, false));
        var percents = Map.of("quiz", Map.of("asha", 100.0), "final", Map.of("asha", 60.0));
        var result = Ranking.series(tests, Set.of("asha"), percents, Map.of());
        assertEquals(70.0, result.rows().get("asha").percent());
        assertTrue(result.provisional());
    }

    @Test
    @DisplayName("series: a student with nothing to average is not ranked")
    void unranked() {
        var tests = List.of(new Ranking.TestRef("t1", 1, true, true));
        var result = Ranking.series(tests, Set.of("asha", "exempted"),
                Map.of("t1", Map.of("asha", 50.0)), Map.of("t1", Set.of("exempted")));
        assertEquals(List.of("exempted"), result.unranked());
        assertEquals(1, result.placed().size());
        var none = Ranking.series(List.of(new Ranking.TestRef("open", 1, true, false)), Set.of("asha"), Map.of(), Map.of());
        assertTrue(none.placed().isEmpty());
        assertEquals(List.of("asha"), none.unranked());
    }

    @Test
    @DisplayName("a test set for another batch is neither a miss nor an exemption")
    void testForAnotherBatch() {
        List<Ranking.TestRef> tests = List.of(new Ranking.TestRef("everyone", 1, true, true), new Ranking.TestRef("morning-only", 1, true, true));
        Map<String, Map<String, Double>> percents = Map.of(
                "everyone", Map.of("asha", 80.0, "evening-student", 80.0),
                "morning-only", Map.of("asha", 40.0));
        var plain = Ranking.series(tests, Set.of("asha", "evening-student"), percents, Map.of());
        assertEquals(40.0, plain.rows().get("evening-student").percent(), "without the rule, the other batch's test counts as zero");

        var fair = Ranking.series(tests, Set.of("asha", "evening-student"), percents, Map.of(), Map.of("morning-only", Set.of("evening-student")));
        assertEquals(80.0, fair.rows().get("evening-student").percent());
        assertEquals(0, fair.rows().get("evening-student").missed());
        assertEquals(0, fair.rows().get("evening-student").exempt());
        assertEquals(1, fair.rows().get("evening-student").counted());
        assertEquals(60.0, fair.rows().get("asha").percent());
        assertEquals(1, fair.placed().stream().filter(x -> x.userId().equals("evening-student")).findFirst().orElseThrow().rank());
    }
}
