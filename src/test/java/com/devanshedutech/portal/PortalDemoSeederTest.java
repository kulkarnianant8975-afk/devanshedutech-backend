package com.devanshedutech.portal;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.service.Leaderboards;
import com.devanshedutech.repository.CourseRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** The development example has known outcomes. If seeding or ranking drifts, this says so. */
@SpringBootTest(properties = {"app.portal.enabled=true", "app.portal.demo-data=true"})
class PortalDemoSeederTest {

    @Autowired CourseRepository courses;
    @Autowired TestSeriesRepository seriesRepo;
    @Autowired AssessmentRepository tests;
    @Autowired StudentProfileRepository profiles;
    @Autowired Leaderboards leaderboards;

    @Test
    @DisplayName("the demo series ranks as worked out by hand: Dev 1, Asha and Chitra 2, Bala 4, Esha 5")
    void knownOutcome() {
        assertTrue(courses.findById("demo-python-course").isPresent());
        assertTrue(profiles.count() >= 5);
        var weekly = seriesRepo.findByCourseIdOrderByCreatedAtAsc("demo-python-course").stream()
                .filter(s -> s.getTitle().equals("Weekly tests")).findFirst().orElseThrow();
        List<Assessment> inSeries = tests.findBySeriesIdOrderByOpensAtAscCreatedAtAsc(weekly.getId());
        Leaderboards.Board board = leaderboards.forTests(inSeries, "demo-python-course", null, null, null);
        assertTrue(board.released());
        assertFalse(board.provisional());
        Map<String, Integer> ranks = board.top().stream().collect(Collectors.toMap(Leaderboards.Row::name, Leaderboards.Row::rank));
        assertEquals(Map.of("Demo Dev", 1, "Demo Asha", 2, "Demo Chitra", 2, "Demo Bala", 4, "Demo Esha", 5), ranks);
        Map<String, Double> scores = board.top().stream().collect(Collectors.toMap(Leaderboards.Row::name, Leaderboards.Row::score));
        assertEquals(100.0, scores.get("Demo Dev"));
        assertEquals(75.0, scores.get("Demo Asha"));
        assertEquals(25.0, scores.get("Demo Esha"));
    }
}
