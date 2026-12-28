package com.devanshedutech.portal;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.service.QuickTest;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.portal.service.TestSharing;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** A test that exists is given to more students: other batches of its course, or another course. */
@SpringBootTest(properties = {"app.portal.enabled=true"})
class TestSharingTest {

    @Autowired TestSharing sharing;
    @Autowired QuickTest quick;
    @Autowired TestBuilder builder;
    @Autowired CourseRepository courses;
    @Autowired BatchRepository batchRepo;
    @Autowired QuestionRepository questions;
    @Autowired AssessmentRepository tests;
    @Autowired TestSeriesRepository seriesRepo;

    final String staffId = "staff-" + UUID.randomUUID();
    Course science, analytics;
    Batch b50, b57, a1, a2;

    Course course(String name) {
        String id = UUID.randomUUID().toString();
        return courses.save(Course.builder().id(id).name(name + " " + id.substring(0, 6)).slug("share-" + id).build());
    }

    Batch batch(Course c, String name) {
        return batchRepo.save(Batch.builder().id(UUID.randomUUID().toString()).name(name).courseId(c.getId()).courseName(c.getName())
                .startDate(java.time.LocalDate.of(2027, 1, 1)).status("RUNNING").build());
    }

    @BeforeEach
    void setUp() {
        science = course("Data Science");
        analytics = course("Data Analytics");
        b50 = batch(science, "B-50");
        b57 = batch(science, "B-57");
        a1 = batch(analytics, "DA-1");
        a2 = batch(analytics, "DA-2");
    }

    QuickTest.Made make(String title, String mode, Instant closesAt, String batchId) {
        return quick.make(new QuickTest.Input(science.getId(), null, batchId, title, mode, 45, null, closesAt, true, List.of(
                QuickTestTest.choice("Which clause filters groups?", List.of("WHERE", "HAVING", "ORDER BY"), List.of("b"), 2),
                QuickTestTest.choice("Which of these are multi-row functions?", List.of("SUM", "UPPER", "COUNT"), List.of("a", "c"), 3),
                QuickTestTest.written("Explain GROUP BY in two lines.", 5))), staffId);
    }

    Set<String> questionIds(Assessment t) {
        return builder.configOf(t).sectionsOrEmpty().stream().flatMap(s -> s.items().stream()).map(Paper.Item::questionId).collect(Collectors.toSet());
    }

    @Test
    @DisplayName("another batch of the same course gets its own copy on the same questions, published at once")
    void anotherBatch() {
        QuickTest.Made made = make("SQL practice", "PRACTICE", null, b50.getId());
        Assessment source = tests.findById(made.testId()).orElseThrow();
        int bank = questions.findByCourseIdOrderByUpdatedAtDesc(science.getId()).size();

        TestSharing.Result r = sharing.give(source.getId(), new TestSharing.Input(null, List.of(b57.getId()), null, null, true), staffId);
        assertEquals(1, r.given().size());
        assertEquals("PUBLISHED", r.status());
        assertEquals("B-57", r.given().get(0).batch());
        assertEquals(0, r.questionsCopied());
        assertEquals(science.getId(), r.courseId());

        Assessment copy = tests.findById(r.given().get(0).testId()).orElseThrow();
        assertNotEquals(source.getId(), copy.getId());
        assertEquals(source.getTitle(), copy.getTitle());
        assertEquals(source.getPolicy(), copy.getPolicy());
        assertEquals(source.getDurationSeconds(), copy.getDurationSeconds());
        assertEquals(source.getMaxAttempts(), copy.getMaxAttempts());
        assertEquals(questionIds(source), questionIds(copy), "one course: the same questions");
        assertEquals(bank, questions.findByCourseIdOrderByUpdatedAtDesc(science.getId()).size(), "nothing new in the bank");
        TestSeries series = seriesRepo.findById(copy.getSeriesId()).orElseThrow();
        assertEquals(b57.getId(), series.getBatchId());
        assertEquals(b50.getId(), seriesRepo.findById(source.getSeriesId()).orElseThrow().getBatchId(), "the original stays where it was");
    }

    @Test
    @DisplayName("another course gets the questions copied into its own bank once; a second batch there reuses them")
    void anotherCourse() {
        Assessment source = tests.findById(make("SQL practice", "PRACTICE", null, b50.getId()).testId()).orElseThrow();

        TestSharing.Result first = sharing.give(source.getId(), new TestSharing.Input(analytics.getId(), List.of(a1.getId()), null, null, true), staffId);
        assertEquals(3, first.questionsCopied());
        assertEquals("PUBLISHED", first.status());
        assertEquals(analytics.getName(), first.course());
        Assessment copy = tests.findById(first.given().get(0).testId()).orElseThrow();
        assertEquals(analytics.getId(), copy.getCourseId());
        Set<String> ids = questionIds(copy);
        assertEquals(3, ids.size());
        assertTrue(java.util.Collections.disjoint(ids, questionIds(source)), "another course: its own questions");
        Set<String> origins = questionIds(source);
        for (String id : ids) {
            Question q = questions.findById(id).orElseThrow();
            assertEquals(analytics.getId(), q.getCourseId());
            assertEquals("ACTIVE", q.getStatus());
            assertTrue(origins.contains(q.getCopiedFromId()), "each copy remembers its original");
            Question o = questions.findById(q.getCopiedFromId()).orElseThrow();
            assertEquals(o.getBody(), q.getBody());
            assertEquals(o.getAnswerKey(), q.getAnswerKey());
            assertEquals(o.getTitle(), q.getTitle());
        }
        assertEquals(builder.configOf(source).sectionsOrEmpty().get(0).items().stream().map(Paper.Item::marks).toList(),
                builder.configOf(copy).sectionsOrEmpty().get(0).items().stream().map(Paper.Item::marks).toList(), "the same marks, in the same order");

        TestSharing.Result second = sharing.give(source.getId(), new TestSharing.Input(analytics.getId(), List.of(a2.getId()), null, null, true), staffId);
        assertEquals(0, second.questionsCopied(), "the copies made the first time are used again");
        assertEquals(ids, questionIds(tests.findById(second.given().get(0).testId()).orElseThrow()));
        assertEquals(3, questions.findByCourseIdOrderByUpdatedAtDesc(analytics.getId()).size());

        // Giving the copy back towards its first course finds the originals: no third set of questions.
        TestSharing.Result back = sharing.give(copy.getId(), new TestSharing.Input(science.getId(), List.of(b57.getId()), null, null, true), staffId);
        assertEquals(0, back.questionsCopied());
        assertEquals(questionIds(source), questionIds(tests.findById(back.given().get(0).testId()).orElseThrow()));
    }

    @Test
    @DisplayName("every student of another course, in one copy")
    void wholeOtherCourse() {
        Assessment source = tests.findById(make("SQL practice", "PRACTICE", null, null).testId()).orElseThrow();
        TestSharing.Result r = sharing.give(source.getId(), new TestSharing.Input(analytics.getId(), List.of(), null, null, true), staffId);
        assertEquals(1, r.given().size());
        assertNull(r.given().get(0).batch());
        assertNull(seriesRepo.findById(tests.findById(r.given().get(0).testId()).orElseThrow().getSeriesId()).orElseThrow().getBatchId());
    }

    @Test
    @DisplayName("nobody gets the same test twice")
    void noDoubles() {
        Assessment source = tests.findById(make("SQL practice", "PRACTICE", null, b50.getId()).testId()).orElseThrow();
        var same = assertThrows(ResponseStatusException.class, () -> sharing.give(source.getId(), new TestSharing.Input(null, List.of(b50.getId()), null, null, true), staffId));
        assertTrue(same.getReason().contains("B-50 already has"), same.getReason());
        var whole = assertThrows(ResponseStatusException.class, () -> sharing.give(source.getId(), new TestSharing.Input(null, List.of(), null, null, true), staffId));
        assertTrue(whole.getReason().contains("already has a test called"), whole.getReason());

        Assessment everyone = tests.findById(make("Weekly quiz", "PRACTICE", null, null).testId()).orElseThrow();
        var included = assertThrows(ResponseStatusException.class, () -> sharing.give(everyone.getId(), new TestSharing.Input(null, List.of(b57.getId()), null, null, true), staffId));
        assertTrue(included.getReason().contains("that includes B-57"), included.getReason());

        var foreign = assertThrows(ResponseStatusException.class, () -> sharing.give(source.getId(), new TestSharing.Input(analytics.getId(), List.of(b57.getId()), null, null, true), staffId));
        assertTrue(foreign.getReason().contains("is not a batch of"), foreign.getReason());
        assertEquals(1, tests.findByCourseId(science.getId()).stream().filter(t -> t.getTitle().equals("SQL practice")).count(), "a refusal leaves nothing behind");
    }

    @Test
    @DisplayName("an exam needs its own closing time for the new students; without one it can be kept for later")
    void exam() {
        Instant closes = Instant.now().plus(Duration.ofDays(1));
        Assessment source = tests.findById(make("Unit exam", "EXAM", closes, b50.getId()).testId()).orElseThrow();

        var none = assertThrows(ResponseStatusException.class, () -> sharing.give(source.getId(), new TestSharing.Input(null, List.of(b57.getId()), null, null, true), staffId));
        assertTrue(none.getReason().contains("when the exam closes"), none.getReason());

        Instant theirs = Instant.now().plus(Duration.ofDays(3));
        Instant opens = Instant.now().plus(Duration.ofDays(2));
        TestSharing.Result r = sharing.give(source.getId(), new TestSharing.Input(null, List.of(b57.getId()), opens, theirs, true), staffId);
        Assessment copy = tests.findById(r.given().get(0).testId()).orElseThrow();
        assertEquals("PUBLISHED", copy.getStatus());
        assertEquals(theirs.getEpochSecond(), copy.getClosesAt().getEpochSecond());
        assertEquals(opens.getEpochSecond(), copy.getOpensAt().getEpochSecond());
        assertEquals(source.getPolicy(), copy.getPolicy());
        assertNull(copy.getResultsReleasedAt());

        TestSharing.Result later = sharing.give(source.getId(), new TestSharing.Input(analytics.getId(), List.of(a1.getId()), null, null, false), staffId);
        assertEquals("DRAFT", later.status());
    }
}
