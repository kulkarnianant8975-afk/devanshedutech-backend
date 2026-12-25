package com.devanshedutech.portal;

import com.devanshedutech.model.Course;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.service.QuickTest;
import com.devanshedutech.portal.service.TestBuilder;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The one-screen test maker: questions written with the test, saved together or not at all. */
@SpringBootTest(properties = {"app.portal.enabled=true"})
class QuickTestTest {

    @Autowired QuickTest quick;
    @Autowired TestBuilder builder;
    @Autowired CourseRepository courses;
    @Autowired QuestionRepository questions;
    @Autowired AssessmentRepository tests;
    @Autowired TestSeriesRepository seriesRepo;

    final String staffId = "staff-" + UUID.randomUUID();
    Course course;

    @BeforeEach
    void setUp() {
        String id = UUID.randomUUID().toString();
        course = courses.save(Course.builder().id(id).name("Quick " + id.substring(0, 6)).slug("quick-" + id).build());
    }

    static QuickTest.Item choice(String prompt, List<String> options, List<String> correct, double marks) {
        List<Paper.Option> opts = new java.util.ArrayList<>();
        for (int i = 0; i < options.size(); i++) opts.add(new Paper.Option(String.valueOf((char) ('a' + i)), options.get(i)));
        return new QuickTest.Item(null, new QuickTest.NewQuestion(correct.size() > 1 ? "MULTIPLE_CHOICE" : "SINGLE_CHOICE", null,
                new Paper.Body(prompt, opts, null, null, null, null),
                new Paper.Key(correct, null, null, null, null, null, null, null, null, null, null)), marks);
    }

    static QuickTest.Item written(String prompt, double marks) {
        return new QuickTest.Item(null, new QuickTest.NewQuestion("MANUAL", null, new Paper.Body(prompt, null, null, null, null, null),
                new Paper.Key(null, null, null, null, null, null, null, "Any clear answer.", null, null, null)), marks);
    }

    QuickTest.Input input(String title, String mode, Instant closesAt, boolean publish, List<QuickTest.Item> items) {
        return new QuickTest.Input(course.getId(), null, null, title, mode, 20, null, closesAt, publish, items);
    }

    @Test
    @DisplayName("a practice test with typed questions is published in one call, in a series made for it")
    void practice() {
        QuickTest.Made made = quick.make(input("Week 1 quiz", "PRACTICE", null, true, List.of(
                choice("Which keyword defines a function in Python?", List.of("func", "def", "function", "lambda"), List.of("b"), 1),
                choice("Which of these are loops?", List.of("for", "if", "while"), List.of("a", "c"), 2),
                written("Explain what a variable is, in two lines.", 5))), staffId);
        assertEquals("PUBLISHED", made.status());
        assertEquals(3, made.questions());
        assertEquals(8.0, made.marks());

        Assessment t = tests.findById(made.testId()).orElseThrow();
        assertEquals("PRACTICE", t.getPolicy());
        assertEquals("DAILY_PRACTICE", t.getKind());
        assertEquals(20 * 60, t.getDurationSeconds());
        assertEquals(3, t.getMaxAttempts(), "practice allows three tries unless told otherwise");
        TestSeries series = seriesRepo.findById(t.getSeriesId()).orElseThrow();
        assertEquals(QuickTest.SERIES_TITLE, series.getTitle());
        assertEquals("PUBLISHED", series.getStatus());

        var bank = questions.findByCourseIdOrderByUpdatedAtDesc(course.getId());
        assertEquals(3, bank.size(), "the questions are kept in the bank for next time");
        assertTrue(bank.stream().anyMatch(q -> "Which keyword defines a function in Python?".equals(q.getTitle())), "named from its first line");

        // A second test goes into the same series, and can reuse a question from the bank.
        String reused = bank.get(0).getId();
        QuickTest.Made second = quick.make(input("Week 2 quiz", "PRACTICE", null, true, List.of(new QuickTest.Item(reused, null, 4.0))), staffId);
        assertEquals(series.getId(), tests.findById(second.testId()).orElseThrow().getSeriesId());
        assertEquals(4.0, second.marks());
        assertEquals(3, questions.findByCourseIdOrderByUpdatedAtDesc(course.getId()).size());
    }

    @Test
    @DisplayName("one bad question stops the whole test, says which one, and leaves nothing behind")
    void allOrNothing() {
        ResponseStatusException refused = assertThrows(ResponseStatusException.class, () -> quick.make(input("Broken", "PRACTICE", null, true, List.of(
                choice("A good question?", List.of("yes", "no"), List.of("a"), 1),
                choice("Nobody ticked the answer", List.of("x", "y"), List.of(), 1))), staffId));
        assertEquals(409, refused.getStatusCode().value());
        assertTrue(refused.getReason().startsWith("Question 2: "), refused.getReason());
        assertTrue(refused.getReason().contains("Mark the correct option"), refused.getReason());
        assertTrue(questions.findByCourseIdOrderByUpdatedAtDesc(course.getId()).isEmpty(), "the good question was not saved on its own");
        assertTrue(tests.findByCourseId(course.getId()).isEmpty());
        assertTrue(seriesRepo.findByCourseIdOrderByCreatedAtAsc(course.getId()).isEmpty());

        assertEquals(400, assertThrows(ResponseStatusException.class, () -> quick.make(input(" ", "PRACTICE", null, true, List.of(written("q", 1))), staffId)).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> quick.make(input("Empty", "PRACTICE", null, true, List.of()), staffId)).getStatusCode().value());
    }

    @Test
    @DisplayName("an exam needs a closing time, takes one try, and can be saved for later without one")
    void exam() {
        ResponseStatusException noClose = assertThrows(ResponseStatusException.class,
                () -> quick.make(input("Unit test 1", "EXAM", null, true, List.of(written("Explain a loop.", 10))), staffId));
        assertTrue(noClose.getReason().contains("closing time"), noClose.getReason());

        QuickTest.Made draft = quick.make(input("Unit test 1", "EXAM", null, false, List.of(written("Explain a loop.", 10))), staffId);
        assertEquals("DRAFT", draft.status());

        Instant closes = Instant.now().plus(Duration.ofDays(2));
        QuickTest.Made made = quick.make(input("Unit test 2", "EXAM", closes, true, List.of(written("Explain a loop.", 10))), staffId);
        Assessment t = tests.findById(made.testId()).orElseThrow();
        assertEquals("PUBLISHED", t.getStatus());
        assertEquals("STANDARD", t.getPolicy());
        assertEquals("TOPIC_QUIZ", t.getKind());
        assertEquals(1, t.getMaxAttempts());
        assertEquals(closes.getEpochSecond(), t.getClosesAt().getEpochSecond());
        assertEquals(5, builder.configOf(t).autoSubmitAt(), "the five-leaves rule applies to an exam made this way");
    }

    @Test
    @DisplayName("the ready-made college tables are always offered")
    void tables() {
        var sets = quick.tableSets();
        assertEquals("college", sets.get(0).id());
        assertEquals(2, sets.get(0).fixtures().size(), "a second set of rows guards against made-to-fit answers");
        assertNotEquals(sets.get(0).fixtures().get(0).setup(), sets.get(0).fixtures().get(1).setup());
    }
}
