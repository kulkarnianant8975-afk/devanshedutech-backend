package com.devanshedutech.portal;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.service.QuickTest;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentViews;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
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
    @Autowired AttemptService attemptService;
    @Autowired StudentAccounts accounts;
    @Autowired StudentViews views;
    @Autowired LeadRepository leads;
    @Autowired BatchRepository batchRepo;
    static long phone = 7300000000L + (System.nanoTime() % 90000000L);

    User student(String name) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name)
                .mobileNumber(String.valueOf(phone++)).stage(Stage.ENROLLED).courseId(course.getId()).build());
        User u = accounts.createFromLead(lead.getId(), null, staffId).user();
        accounts.enrol(u.getId(), course.getId(), null, "PAID", "ACTIVE", null, staffId);
        return u;
    }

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

    @Test
    @DisplayName("a paper in parts: in a 'solve any 2 of 3' part only the two best answers count, and it is worth two questions")
    void solveAnyTwo() {
        var parts = List.of(
                new QuickTest.Part("Part A: all compulsory", null, List.of(
                        choice("A1?", List.of("yes", "no"), List.of("a"), 1), choice("A2?", List.of("yes", "no"), List.of("a"), 1))),
                new QuickTest.Part("Part B: solve any 2", 2, List.of(
                        choice("B1?", List.of("yes", "no"), List.of("a"), 5), choice("B2?", List.of("yes", "no"), List.of("a"), 5),
                        choice("B3?", List.of("yes", "no"), List.of("a"), 5))));
        QuickTest.Made made = quick.make(new QuickTest.Input(course.getId(), null, null, "Paper in parts", "PRACTICE", 30, null, null, true, null,
                parts, "Basics", false, false, 50.0), staffId);
        assertEquals(5, made.questions());
        assertEquals(12.0, made.marks(), "2 + two of the three fives");
        Assessment t = tests.findById(made.testId()).orElseThrow();
        assertEquals(50.0, builder.configOf(t).passPercentOr(40));
        assertEquals("Basics", builder.configOf(t).syllabus());

        java.util.function.BiFunction<User, List<String>, Attempt> sit = (who, rightOnes) -> {
            Attempt a = attemptService.start(who, t.getId(), false).attempt();
            List<AttemptService.SaveItem> saved = new java.util.ArrayList<>();
            for (var q : attemptService.frozenOf(a).allQuestions()) {
                if (rightOnes.contains("skip:" + q.body().prompt())) continue;
                String pick = rightOnes.contains(q.body().prompt()) ? "a" : "b";
                saved.add(new AttemptService.SaveItem(q.id(), 1, new Paper.Response(List.of(pick), null, null), false, true));
            }
            attemptService.save(who, a.getId(), a.getLeaseId(), saved);
            return attemptService.submit(who, a.getId(), a.getLeaseId());
        };
        // All three of part B right: still only two count.
        Attempt all = sit.apply(student("Asha"), List.of("A1?", "A2?", "B1?", "B2?", "B3?"));
        assertEquals(12.0, all.getMaxScore());
        assertEquals(12.0, all.getScore());
        assertEquals(100.0, all.getPercent());
        // Two right and one wrong in part B: the wrong one is the one left out.
        Attempt two = sit.apply(student("Bala"), List.of("A1?", "B1?", "B3?"));
        assertEquals(11.0, two.getScore());
        assertEquals(12.0, two.getMaxScore());
        // One right, two not tried: 5 of the 10.
        Attempt one = sit.apply(student("Chitra"), List.of("A1?", "A2?", "B2?", "skip:B1?", "skip:B3?"));
        assertEquals(7.0, one.getScore());
        assertEquals(true, one.getPassed(), "7 of 12 is above the 50% pass mark");

        @SuppressWarnings("unchecked")
        var shown = (List<java.util.Map<String, Object>>) views.testDetails(student("Dev"), t.getId()).get("sections");
        assertEquals(10.0, shown.get(1).get("marks"), "the part is shown as worth two questions");
        assertEquals(2, shown.get(1).get("countBest"));

        // The number that count must fit the part, and the marks in it must be equal.
        var bad = assertThrows(ResponseStatusException.class, () -> quick.make(new QuickTest.Input(course.getId(), null, null, "Uneven", "PRACTICE", 30, null, null, true, null,
                List.of(new QuickTest.Part("Any 1", 1, List.of(choice("X?", List.of("y", "n"), List.of("a"), 2), choice("Y?", List.of("y", "n"), List.of("a"), 3)))),
                null, false, false, null), staffId));
        assertTrue(bad.getReason().contains("same marks"), bad.getReason());
    }

    @Test
    @DisplayName("one exam for two of three batches: a strict copy for each ticked batch on the same questions, with the teacher's instructions")
    void severalBatches() {
        Batch b50 = batchRepo.save(Batch.builder().id(UUID.randomUUID().toString()).name("B-50").courseId(course.getId()).courseName(course.getName()).startDate(java.time.LocalDate.of(2027, 1, 1)).status("RUNNING").build());
        Batch b55 = batchRepo.save(Batch.builder().id(UUID.randomUUID().toString()).name("B55").courseId(course.getId()).courseName(course.getName()).startDate(java.time.LocalDate.of(2027, 1, 1)).status("RUNNING").build());
        Batch b57 = batchRepo.save(Batch.builder().id(UUID.randomUUID().toString()).name("B-57").courseId(course.getId()).courseName(course.getName()).startDate(java.time.LocalDate.of(2027, 1, 1)).status("RUNNING").build());
        Instant closes = Instant.now().plus(Duration.ofDays(1));
        QuickTest.Made made = quick.make(new QuickTest.Input(course.getId(), null, null, "Unit exam", "EXAM", 60, null, closes, true,
                List.of(choice("Q1?", List.of("yes", "no"), List.of("a"), 1), written("Q2?", 4)),
                null, null, false, false, null, null, List.of(b50.getId(), b57.getId()), true, "Keep your ID card on the desk. Rough work on paper only."), staffId);
        assertEquals(2, made.tests());
        assertEquals(2, questions.findByCourseIdOrderByUpdatedAtDesc(course.getId()).size(), "the questions are saved once and shared");

        List<Assessment> all = tests.findByCourseId(course.getId());
        assertEquals(2, all.size());
        java.util.Set<String> batchesOfTests = new java.util.HashSet<>();
        for (Assessment t : all) {
            assertEquals("STRICT", t.getPolicy());
            assertEquals("PUBLISHED", t.getStatus());
            assertEquals("Keep your ID card on the desk. Rough work on paper only.", builder.configOf(t).integrityRules());
            batchesOfTests.add(seriesRepo.findById(t.getSeriesId()).orElseThrow().getBatchId());
        }
        assertEquals(java.util.Set.of(b50.getId(), b57.getId()), batchesOfTests, "nothing for the batch that was not ticked");
        assertFalse(batchesOfTests.contains(b55.getId()));
        assertEquals(builder.configOf(all.get(0)).sections().get(0).items(), builder.configOf(all.get(1)).sections().get(0).items(), "the same paper in both");
    }
}
