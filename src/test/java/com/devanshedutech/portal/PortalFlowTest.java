package com.devanshedutech.portal;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Permission;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Exemption;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.StaffScope;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.ExemptionRepository;
import com.devanshedutech.portal.repo.IntegrityEventRepository;
import com.devanshedutech.portal.repo.ScoreChangeRepository;
import com.devanshedutech.portal.repo.StaffScopeRepository;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.Json;
import com.devanshedutech.portal.service.Leaderboards;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentViews;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.portal.service.TestOperations;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The portal end to end against a real database: an instructor builds a test, students sit it,
 * things go wrong in the ways exams go wrong, and the results and ranks come out right.
 */
@SpringBootTest(properties = "app.portal.enabled=true")
class PortalFlowTest {

    /** A clock the test can move, because waiting half an hour for a deadline is not a test. */
    static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2027-01-10T04:30:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    @Autowired PortalAccess access;
    @Autowired StudentAccounts accounts;
    @Autowired TestBuilder builder;
    @Autowired TestOperations operations;
    @Autowired AttemptService attemptService;
    @Autowired StudentViews views;
    @Autowired Leaderboards leaderboards;
    @Autowired CourseRepository courses;
    @Autowired BatchRepository batches;
    @Autowired LeadRepository leads;
    @Autowired UserRepository users;
    @Autowired AttemptRepository attempts;
    @Autowired IntegrityEventRepository events;
    @Autowired ExemptionRepository exemptions;
    @Autowired ScoreChangeRepository changes;
    @Autowired StaffScopeRepository scopes;

    final MovableClock clock = new MovableClock();
    Course course;
    Batch morning, evening;
    String staffId = "staff-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        access.setClock(clock);
        course = newCourse("Python");
        morning = newBatch(course, "Morning");
        evening = newBatch(course, "Evening");
    }

    @AfterEach
    void restoreClock() {
        access.setClock(Clock.systemUTC());
    }

    // ------------------------------------------------------------------ fixtures

    Course newCourse(String name) {
        String id = UUID.randomUUID().toString();
        return courses.save(Course.builder().id(id).name(name + " " + id.substring(0, 6)).slug("c-" + id).build());
    }

    Batch newBatch(Course c, String name) {
        return batches.save(Batch.builder().id(UUID.randomUUID().toString()).courseId(c.getId()).courseName(c.getName())
                .name(name).startDate(LocalDate.of(2027, 1, 1)).status("OPEN").build());
    }

    static long phoneCounter = 7000000000L + (System.nanoTime() % 100000000L);

    User newStudent(String name, Course c, Batch b) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name)
                .mobileNumber(String.valueOf(phoneCounter++)).stage(Stage.ENROLLED).courseId(c.getId()).build());
        StudentAccounts.Created created = accounts.createFromLead(lead.getId(), null, staffId);
        accounts.enrol(created.user().getId(), c.getId(), b == null ? null : b.getId(), "PAID", "ACTIVE", null, staffId);
        return created.user();
    }

    Question choice(Course c, String title, String topic, String correct) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(c.getId(), "SINGLE_CHOICE", title, "Basics", topic, null,
                "EASY", "ACTIVE",
                new Paper.Body("Pick one: " + title, List.of(new Paper.Option("a", "A"), new Paper.Option("b", "B"),
                        new Paper.Option("c", "C")), null, null, null, null),
                new Paper.Key(List.of(correct), null, null, null, null, "Because " + correct, null, null), 4.0), staffId);
    }

    Question numeric(Course c, String title, double value) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(c.getId(), "NUMERIC", title, "Basics", "Arithmetic", null,
                "EASY", "ACTIVE", new Paper.Body(title, null, null, null, null, null),
                new Paper.Key(null, value, 0.01, null, null, "Worked answer", null, null), 2.0), staffId);
    }

    Question manual(Course c, String title) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(c.getId(), "DEBUGGING", title, "Basics", "Debugging", null,
                "MEDIUM", "ACTIVE", new Paper.Body(title, null, "for i in range(10) print(i)", "python", null, null),
                new Paper.Key(null, null, null, null, null, "Missing colon", null, "2 marks for the colon"), 4.0), staffId);
    }

    TestSeries series(Course c, Batch b, String title) {
        return builder.saveSeries(null, new TestBuilder.SeriesInput(c.getId(), b == null ? null : b.getId(), title, null,
                "Basics", null, null, "DRAFT"), staffId);
    }

    Assessment test(TestSeries s, String title, String policy, Paper.Config config, List<Question> qs, double negative) {
        List<Paper.Item> items = qs.stream().map(q -> new Paper.Item(q.getId(), q.getDefaultMarks(), negative, null)).toList();
        Paper.Config withItems = new Paper.Config(config.syllabus(), config.allowedTools(), config.integrityRules(),
                config.passPercent(), config.rankingPolicy(), config.shuffleQuestions(), config.shuffleOptions(),
                config.strikeThreshold(), config.autoSubmitOnStrikes(), config.showSolutions(), config.floorAtZero(),
                List.of(new Paper.Section("s1", "Section A", null, true, items)));
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), title, "TOPIC_QUIZ", policy,
                clock.instant().minusSeconds(60), clock.instant().plusSeconds(3 * 3600), 1800, 1, null, 1.0, true, false,
                withItems), staffId);
        return builder.publish(t.getId());
    }

    Assessment simpleTest(TestSeries s, String title, List<Question> qs) {
        return test(s, title, "STANDARD", Paper.Config.empty(), qs, 1);
    }

    static AttemptService.SaveItem pick(Question q, int revision, String option) {
        return new AttemptService.SaveItem(q.getId(), revision, new Paper.Response(List.of(option), null, null), false, true);
    }

    /** Sits a whole test in one go and returns the finished attempt. */
    Attempt sit(User student, Assessment t, List<AttemptService.SaveItem> answers) {
        Attempt a = attemptService.start(student, t.getId(), false).attempt();
        attemptService.save(student, a.getId(), a.getLeaseId(), answers);
        return attemptService.submit(student, a.getId(), a.getLeaseId());
    }

    Authentication signedIn(User u) {
        var principal = new org.springframework.security.core.userdetails.User(u.getEmail(), "x", List.of());
        return new UsernamePasswordAuthenticationToken(principal, null, List.of());
    }

    User newStaff(Role role) {
        User u = User.builder().id(UUID.randomUUID().toString()).email(UUID.randomUUID() + "@staff.test")
                .displayName("Staff").active(true).build();
        u.setRole(role);
        return users.save(u);
    }

    // ------------------------------------------------------------------ the full path

    @Test
    @DisplayName("instructor builds a mixed test, a student sits it, an answer is marked, results and rank come out")
    void fullPath() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Lists", "Lists", "b");
        Question q2 = numeric(course, "What is 7 / 2?", 3.5);
        Question q3 = manual(course, "Fix the loop");
        Assessment t = simpleTest(series(course, null, "Week 1"), "Quiz 1", List.of(q1, q2, q3));

        // Before starting: the details a student must see.
        Map<String, Object> details = views.testDetails(asha, t.getId());
        assertEquals("AVAILABLE", details.get("state"));
        assertEquals(10.0, details.get("totalMarks"));
        assertEquals(true, details.get("negativeMarking"));

        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        String lease = a.getLeaseId();

        // The paper a student receives holds no key, no explanation and no rubric.
        String paperJson = Json.write(views.paper(a));
        assertFalse(paperJson.contains("Because b"), "explanation leaked");
        assertFalse(paperJson.contains("Missing colon"), "manual key leaked");
        assertFalse(paperJson.contains("\"correct\""), "answer key leaked");
        assertFalse(paperJson.contains("\"tolerance\""), "numeric key leaked");
        assertFalse(paperJson.contains("keySnapshot"));

        var saved = attemptService.save(asha, a.getId(), lease, List.of(
                pick(q1, 1, "b"),
                new AttemptService.SaveItem(q2.getId(), 1, new Paper.Response(null, "3.5", null), false, true),
                new AttemptService.SaveItem(q3.getId(), 1, new Paper.Response(null, null, "add a colon after range(10)"), true, true)));
        assertTrue(saved.stream().allMatch(AttemptService.Saved::accepted));

        // A save carrying an older revision is refused and told what the server holds.
        var stale = attemptService.save(asha, a.getId(), lease, List.of(pick(q1, 1, "a")));
        assertFalse(stale.get(0).accepted());
        assertEquals(List.of("b"), stale.get(0).response().selected());
        // The same save arriving twice is not a conflict.
        assertTrue(attemptService.save(asha, a.getId(), lease, List.of(pick(q1, 1, "b"))).get(0).accepted());

        Attempt submitted = attemptService.submit(asha, a.getId(), lease);
        assertEquals(Kinds.AWAITING_REVIEW, submitted.getStatus(), "the debugging answer waits for a person");
        assertNotNull(submitted.getReceiptId());
        // Pressing submit again returns the same receipt and changes nothing.
        Attempt again = attemptService.submit(asha, a.getId(), lease);
        assertEquals(submitted.getReceiptId(), again.getReceiptId());
        assertEquals(submitted.getSubmittedAt(), again.getSubmittedAt());

        // Held back until release.
        Map<String, Object> held = views.result(asha, a.getId());
        assertEquals(false, held.get("released"));
        assertNull(held.get("score"));
        assertFalse(leaderboards.forTest(t, asha.getId(), null).released());

        // Results cannot go out while the test is open or an answer is unmarked.
        assertThrows(ResponseStatusException.class, () -> operations.release(t.getId()));
        operations.close(t.getId());
        ResponseStatusException unmarked = assertThrows(ResponseStatusException.class, () -> operations.release(t.getId()));
        assertTrue(unmarked.getReason().contains("to mark"));

        Attempt marked = attemptService.manualMark(a.getId(), q3.getId(), 3, "Right idea, say where", staffId, null);
        assertEquals(Kinds.GRADED, marked.getStatus());
        assertEquals(9.0, marked.getScore());
        operations.release(t.getId());

        Map<String, Object> result = views.result(asha, a.getId());
        assertEquals(true, result.get("released"));
        assertEquals(9.0, result.get("score"));
        assertEquals(90.0, result.get("percent"));
        assertEquals(true, result.get("passed"));
        assertEquals(true, result.get("solutionsShown"), "the test is closed, so solutions may be shown");
        Leaderboards.Board rank = (Leaderboards.Board) result.get("rank");
        assertEquals(1, rank.me().rank());
        assertEquals("You", rank.me().name());

        // The dashboard now shows the score.
        Map<String, Object> dashboard = views.dashboard(asha);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recent = (List<Map<String, Object>>) dashboard.get("recent");
        assertEquals(90.0, recent.get(0).get("percent"));
    }

    // ------------------------------------------------------------------ reliability

    @Test
    @DisplayName("time runs out with the browser closed: the saved answers are submitted by the server")
    void expiryWithClosedTab() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Tuples", "Tuples", "a");
        Question q2 = choice(course, "Sets", "Sets", "c");
        Assessment t = simpleTest(series(course, null, "Week 2"), "Quiz 2", List.of(q1, q2));

        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "a")));
        // The student closes the laptop. Nothing else arrives from the browser.
        clock.advance(Duration.ofMinutes(31));
        assertTrue(attemptService.finalizeExpired() >= 1);

        Attempt done = attempts.findById(a.getId()).orElseThrow();
        assertEquals(Kinds.GRADED, done.getStatus());
        assertEquals("EXPIRY", done.getFinalizedBy());
        assertEquals(a.getDeadlineAt(), done.getSubmittedAt(), "submitted at the deadline, not when the job ran");
        assertEquals(4.0, done.getScore(), "the one saved answer counts; the unanswered one is 0, not a penalty");

        // Running the job again, or a late save, changes nothing.
        attemptService.finalizeExpired();
        PortalProblem late = assertThrows(PortalProblem.class,
                () -> attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q2, 1, "c"))));
        assertEquals("FINISHED", late.code());
        assertEquals(4.0, attempts.findById(a.getId()).orElseThrow().getScore());
    }

    @Test
    @DisplayName("a save just after the deadline is accepted; one well after is not")
    void graceWindow() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Dicts", "Dicts", "a");
        Assessment t = simpleTest(series(course, null, "Week 2b"), "Quiz 2b", List.of(q1));
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        clock.advance(Duration.ofSeconds(1803));
        assertTrue(attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "a"))).get(0).accepted());
        clock.advance(Duration.ofSeconds(10));
        assertEquals("FINISHED", assertThrows(PortalProblem.class,
                () -> attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 2, "b")))).code());
        assertEquals(4.0, attempts.findById(a.getId()).orElseThrow().getScore());
    }

    @Test
    @DisplayName("starting late does not extend past the hard close; extra time does")
    void lateStartAndExtraTime() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Strings", "Strings", "a");
        Assessment t = simpleTest(series(course, null, "Week 3"), "Quiz 3", List.of(q1));
        // Ten minutes before the close, with a thirty-minute paper.
        clock.advance(Duration.ofSeconds(3 * 3600 - 600));
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        assertEquals(t.getClosesAt(), a.getDeadlineAt());

        Attempt extended = attemptService.extend(a.getId(), 300);
        assertEquals(t.getClosesAt().plusSeconds(300), extended.getDeadlineAt());
        clock.advance(Duration.ofSeconds(700));
        assertTrue(attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "a"))).get(0).accepted(),
                "still inside the extra time");
    }

    @Test
    @DisplayName("a second tab cannot quietly take over; when it does, the first stops saving")
    void conflictingSessions() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Loops", "Loops", "a");
        Assessment t = simpleTest(series(course, null, "Week 4"), "Quiz 4", List.of(q1));

        Attempt first = attemptService.start(asha, t.getId(), false).attempt();
        String firstLease = first.getLeaseId();

        PortalProblem elsewhere = assertThrows(PortalProblem.class, () -> attemptService.start(asha, t.getId(), false));
        assertEquals("ACTIVE_ELSEWHERE", elsewhere.code());

        AttemptService.Started second = attemptService.start(asha, t.getId(), true);
        assertTrue(second.resumed());
        assertEquals(first.getId(), second.attempt().getId(), "the same attempt, not a new one");
        assertNotEquals(firstLease, second.attempt().getLeaseId());

        PortalProblem stopped = assertThrows(PortalProblem.class,
                () -> attemptService.save(asha, first.getId(), firstLease, List.of(pick(q1, 1, "a"))));
        assertEquals("SESSION_CONFLICT", stopped.code());
        assertTrue(attemptService.save(asha, first.getId(), second.attempt().getLeaseId(), List.of(pick(q1, 1, "a"))).get(0).accepted());

        var recorded = events.findByAttemptIdOrderByServerAtAsc(first.getId());
        assertEquals(1, recorded.size());
        assertEquals("CONFLICTING_SESSION", recorded.get(0).getType());
        assertEquals(1, attempts.findById(first.getId()).orElseThrow().getStrikes());
    }

    @Test
    @DisplayName("coming back after a crash is a reconnect, not an integrity incident")
    void reconnectAfterCrash() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Files", "Files", "a");
        Assessment t = simpleTest(series(course, null, "Week 5"), "Quiz 5", List.of(q1));
        Attempt first = attemptService.start(asha, t.getId(), false).attempt();
        attemptService.save(asha, first.getId(), first.getLeaseId(), List.of(pick(q1, 1, "a")));

        clock.advance(Duration.ofSeconds(90)); // browser crashed; no heartbeat since
        AttemptService.Started back = attemptService.start(asha, t.getId(), false);
        assertTrue(back.resumed());
        assertEquals(0, back.attempt().getStrikes());
        assertEquals("NETWORK", events.findByAttemptIdOrderByServerAtAsc(first.getId()).get(0).getCategory());
        // The answer saved before the crash is still there.
        @SuppressWarnings("unchecked")
        Map<String, Object> saved = (Map<String, Object>) views.paper(back.attempt()).get("answers");
        assertTrue(saved.containsKey(q1.getId()));
    }

    // ------------------------------------------------------------------ integrity

    @Test
    @DisplayName("one interruption is one strike; a blur alone is none; the threshold flags, it does not submit")
    void integrityEvents() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Functions", "Functions", "a");
        Assessment t = simpleTest(series(course, null, "Week 6"), "Quiz 6", List.of(q1));
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        String lease = a.getLeaseId();

        // Weak signals never count.
        assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "WINDOW_BLUR", null, null).action());
        assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "CLIPBOARD_BLOCKED", null, "paste").action());

        // Switching tab fires several browser events at once: one incident, one warning.
        var first = attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", 4000L, null);
        assertEquals("WARN", first.action());
        assertEquals(1, first.strikes());
        clock.advance(Duration.ofSeconds(3));
        assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", 1000L, null).action());
        assertEquals(1, attempts.findById(a.getId()).orElseThrow().getStrikes());

        clock.advance(Duration.ofSeconds(60));
        assertEquals("WARN", attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", null, null).action());
        clock.advance(Duration.ofSeconds(60));
        var third = attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", null, null);
        assertEquals("FLAGGED", third.action());

        Attempt flagged = attempts.findById(a.getId()).orElseThrow();
        assertTrue(flagged.getFlaggedForReview());
        assertTrue(flagged.isInProgress(), "flagged for a person to look at, never ended by a focus event");
        assertTrue(attemptService.save(asha, a.getId(), lease, List.of(pick(q1, 1, "a"))).get(0).accepted());

        // A dropped connection is kept apart from integrity.
        clock.advance(Duration.ofSeconds(60));
        attemptService.event(asha, a.getId(), lease, "OFFLINE", 20000L, null);
        assertEquals(3, attempts.findById(a.getId()).orElseThrow().getStrikes());
    }

    @Test
    @DisplayName("switching to another window or app is warned and counted like a change of tab; both at once are one incident")
    void leavingForAnotherWindow() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Functions", "Functions", "a");
        Assessment t = simpleTest(series(course, null, "Week 7"), "Quiz 7", List.of(q1));
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        String lease = a.getLeaseId();

        // Alt+Tab to another program: the page stays on screen but its window is no longer in use.
        var first = attemptService.event(asha, a.getId(), lease, "WINDOW_LEFT", 6000L, null);
        assertEquals("WARN", first.action());
        assertEquals(1, first.strikes());
        assertTrue(first.message().contains("You left the test"), first.message());

        // A change of tab reported in the same moment is the same incident, not a second strike.
        clock.advance(Duration.ofSeconds(2));
        assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", 2000L, null).action());
        assertEquals(1, attempts.findById(a.getId()).orElseThrow().getStrikes());

        // A window that lost focus only for an instant is still just noted.
        clock.advance(Duration.ofSeconds(60));
        assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "WINDOW_BLUR", null, null).action());
        assertEquals(1, attempts.findById(a.getId()).orElseThrow().getStrikes());

        clock.advance(Duration.ofSeconds(60));
        assertEquals(2, attemptService.event(asha, a.getId(), lease, "WINDOW_LEFT", 15000L, null).strikes());
    }

    @Test
    @DisplayName("a strict test submits on repeated violations only when it said it would")
    void strictAutoSubmit() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Classes", "Classes", "a");
        Paper.Config strict = new Paper.Config(null, null, "Stay in fullscreen.", 40.0, "FIRST", false, false, 2, true, true, true, List.of());
        Assessment t = test(series(course, null, "Final"), "Final exam", "STRICT", strict, List.of(q1), 1);
        assertEquals(true, views.testDetails(asha, t.getId()).get("autoSubmitOnStrikes"), "disclosed before the start");

        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "a")));
        assertEquals("WARN", attemptService.event(asha, a.getId(), a.getLeaseId(), "FULLSCREEN_EXIT", null, null).action());
        clock.advance(Duration.ofSeconds(30));
        assertEquals("SUBMITTED", attemptService.event(asha, a.getId(), a.getLeaseId(), "FULLSCREEN_EXIT", null, null).action());

        Attempt ended = attempts.findById(a.getId()).orElseThrow();
        assertEquals("POLICY", ended.getFinalizedBy());
        assertEquals(4.0, ended.getScore(), "saved work is kept and marked");
    }

    @Test
    @DisplayName("practice is not watched at all")
    void practiceIsUnwatched() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Warm-up", "Lists", "a");
        Assessment t = test(series(course, null, "Practice"), "Daily practice", "PRACTICE", Paper.Config.empty(), List.of(q1), 0);
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        assertEquals("NONE", attemptService.event(asha, a.getId(), a.getLeaseId(), "VISIBILITY_HIDDEN", null, null).action());
        assertTrue(events.findByAttemptIdOrderByServerAtAsc(a.getId()).isEmpty());
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "c")));
        Attempt done = attemptService.submit(asha, a.getId(), a.getLeaseId());
        // Practice results, with the explanation, are there at once and are never ranked.
        Map<String, Object> result = views.result(asha, done.getId());
        assertEquals(true, result.get("released"));
        assertEquals(true, result.get("solutionsShown"));
        assertEquals(false, result.get("ranked"));
    }

    // ------------------------------------------------------------------ access

    @Test
    @DisplayName("a student cannot reach another course's tests or another student's attempt")
    void crossCourseAndCrossStudentDenied() {
        Course sql = newCourse("SQL");
        User asha = newStudent("Asha", course, morning);
        User bala = newStudent("Bala", sql, null);
        Question q1 = choice(course, "Scope", "Scope", "a");
        Assessment pythonTest = simpleTest(series(course, null, "Week 7"), "Quiz 7", List.of(q1));

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> views.testDetails(bala, pythonTest.getId())).getStatusCode().value());
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> attemptService.start(bala, pythonTest.getId(), false)).getStatusCode().value());
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> views.course(bala, course.getId())).getStatusCode().value());

        Attempt ashas = attemptService.start(asha, pythonTest.getId(), false).attempt();
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> attemptService.requireOwn(bala, ashas.getId())).getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> attemptService.save(bala, ashas.getId(), ashas.getLeaseId(), List.of(pick(q1, 1, "a")))).getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> views.result(bala, ashas.getId())).getStatusCode().value());
    }

    @Test
    @DisplayName("a batch-only series is closed to the other batch; drafts are invisible to everyone")
    void batchAndDraftVisibility() {
        User asha = newStudent("Asha", course, morning);
        User esha = newStudent("Esha", course, evening);
        Question q1 = choice(course, "Batch only", "Lists", "a");
        Assessment morningOnly = simpleTest(series(course, morning, "Morning revision"), "Morning quiz", List.of(q1));
        assertEquals("AVAILABLE", views.testDetails(asha, morningOnly.getId()).get("state"));
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> views.testDetails(esha, morningOnly.getId())).getStatusCode().value());

        TestSeries s = series(course, null, "Draft series");
        Assessment draft = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), "Not ready", "TOPIC_QUIZ", "STANDARD",
                null, clock.instant().plusSeconds(3600), 600, 1, null, 1.0, true, false, Paper.Config.empty()), staffId);
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> views.testDetails(asha, draft.getId())).getStatusCode().value());
    }

    @Test
    @DisplayName("free, paused and expired enrolments are locked with a reason; attempt limits hold")
    void enrolmentGates() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Gates", "Lists", "a");
        Assessment t = simpleTest(series(course, null, "Week 8"), "Quiz 8", List.of(q1));

        accounts.enrol(asha.getId(), course.getId(), morning.getId(), "FREE", "ACTIVE", null, staffId);
        assertEquals("LOCKED", views.testDetails(asha, t.getId()).get("state"));
        accounts.enrol(asha.getId(), course.getId(), morning.getId(), "PAID", "PAUSED", null, staffId);
        assertEquals("LOCKED", views.testDetails(asha, t.getId()).get("state"));
        accounts.enrol(asha.getId(), course.getId(), morning.getId(), "PAID", "ACTIVE", LocalDate.of(2027, 1, 1), staffId);
        Map<String, Object> expired = views.testDetails(asha, t.getId());
        assertEquals("LOCKED", expired.get("state"));
        assertTrue(String.valueOf(expired.get("reason")).contains("ended"));
        assertEquals("NOT_AVAILABLE", assertThrows(PortalProblem.class, () -> attemptService.start(asha, t.getId(), false)).code());

        accounts.enrol(asha.getId(), course.getId(), morning.getId(), "PAID", "ACTIVE", null, staffId);
        sit(asha, t, List.of(pick(q1, 1, "a")));
        assertEquals("ATTEMPTED", views.testDetails(asha, t.getId()).get("state"));
        assertEquals("NOT_AVAILABLE", assertThrows(PortalProblem.class, () -> attemptService.start(asha, t.getId(), false)).code());
    }

    @Test
    @DisplayName("an instructor works only in the courses assigned to them")
    void staffScope() {
        Course sql = newCourse("SQL");
        User instructor = newStaff(Role.INSTRUCTOR);
        User admin = newStaff(Role.ADMIN);
        User counsellor = newStaff(Role.SALES_EXECUTIVE);
        scopes.save(StaffScope.builder().id(UUID.randomUUID().toString()).userId(instructor.getId()).courseId(course.getId()).build());

        assertDoesNotThrow(() -> access.requireCourse(signedIn(instructor), Permission.ASSESSMENT_MANAGE, course.getId()));
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> access.requireCourse(signedIn(instructor), Permission.ASSESSMENT_VIEW, sql.getId())).getStatusCode().value());
        assertDoesNotThrow(() -> access.requireCourse(signedIn(admin), Permission.ASSESSMENT_MANAGE, sql.getId()));
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> access.requireStaff(signedIn(counsellor), Permission.ASSESSMENT_VIEW)).getStatusCode().value());
        // A student is not staff, and staff are not students.
        User asha = newStudent("Asha", course, morning);
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> access.requireStaff(signedIn(asha), Permission.ASSESSMENT_VIEW)).getStatusCode().value());
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> access.requireStudent(signedIn(admin))).getStatusCode().value());
    }

    // ------------------------------------------------------------------ authoring

    @Test
    @DisplayName("a test is not published until it is complete, and its paper is fixed once someone has started")
    void publishingRules() {
        TestSeries s = series(course, null, "Week 9");
        Assessment empty = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), "Empty", "TOPIC_QUIZ", "STANDARD",
                null, clock.instant().plusSeconds(3600), 600, 1, null, 1.0, true, false, Paper.Config.empty()), staffId);
        assertTrue(assertThrows(ResponseStatusException.class, () -> builder.publish(empty.getId())).getReason().contains("at least one question"));

        // A coding question needs the code runner. With none set up, the test is refused, never published half-working.
        Question coding = builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "CODING", "Add two numbers", null,
                "Basics", null, "EASY", "ACTIVE",
                new Paper.Body("Print the sum.", null, null, null, null, null,
                        new Paper.CodeSpec(List.of("python"), Map.of(), List.of(), null, null, null), null, null),
                new Paper.Key(null, null, null, null, null, null, null, null,
                        new Paper.CodeKey(List.of(new Paper.TestCase("t1", "1 2", "3", 1.0, true, null)), "EXACT", null,
                                Map.of("python", "print(sum(map(int, input().split())))"), null), null, null), 5.0), staffId);
        builder.verify(coding.getId());
        Paper.Config withCode = new Paper.Config(null, null, null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "A", null, true, List.of(new Paper.Item(coding.getId(), 5.0, 0.0, null)))));
        Assessment lab = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), "Coding lab", "CODING_CHALLENGE", "STANDARD",
                null, clock.instant().plusSeconds(3600), 600, 1, null, 1.0, true, false, withCode), staffId);
        assertTrue(builder.validate(lab, clock.instant()).stream().anyMatch(p -> p.contains("code runner")),
                "a lab is refused until its runner exists, never published half-working");
        // An incomplete coding question says what is missing.
        assertTrue(TestBuilder.questionProblems("CODING", new Paper.Body("x", null, null, null, null, null), null).stream()
                .anyMatch(p -> p.contains("test case")));

        // A question with no correct answer marked cannot be made active.
        assertThrows(ResponseStatusException.class, () -> builder.saveQuestion(null, new TestBuilder.QuestionInput(
                course.getId(), "SINGLE_CHOICE", "No key", null, "Lists", null, "EASY", "ACTIVE",
                new Paper.Body("?", List.of(new Paper.Option("a", "A"), new Paper.Option("b", "B")), null, null, null, null),
                new Paper.Key(List.of(), null, null, null, null, null, null, null), 1.0), staffId));

        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Original wording", "Lists", "a");
        Assessment t = simpleTest(s, "Quiz 9", List.of(q1));
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();

        // The bank moves on; the paper being sat does not.
        Question edited = builder.saveQuestion(q1.getId(), new TestBuilder.QuestionInput(course.getId(), "SINGLE_CHOICE",
                "Changed wording", "Basics", "Lists", null, "EASY", "ACTIVE",
                new Paper.Body("Entirely new question", List.of(new Paper.Option("a", "A"), new Paper.Option("b", "B")), null, null, null, null),
                new Paper.Key(List.of("b"), null, null, null, null, null, null, null), 4.0), staffId);
        assertEquals(2, edited.getVersion());
        Paper.FrozenQuestion frozen = attemptService.frozenOf(attempts.findById(a.getId()).orElseThrow()).allQuestions().get(0);
        assertEquals(1, frozen.version());
        assertEquals("Pick one: Original wording", frozen.body().prompt());
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "a")));
        assertEquals(4.0, attemptService.submit(asha, a.getId(), a.getLeaseId()).getScore(), "marked against the key it was set with");

        // The paper of a test somebody has sat cannot be rewritten; its dates can.
        Paper.Config other = new Paper.Config(null, null, null, 50.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "A", null, true, List.of(new Paper.Item(q1.getId(), 10.0, 0.0, null)))));
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> builder.saveTest(t.getId(),
                new TestBuilder.TestInput(s.getId(), "Quiz 9", "TOPIC_QUIZ", "STANDARD", t.getOpensAt(), t.getClosesAt(),
                        1800, 1, null, 1.0, true, false, other), staffId)).getStatusCode().value());
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> builder.unpublish(t.getId())).getStatusCode().value());
    }

    // ------------------------------------------------------------------ rankings

    @Test
    @DisplayName("ranked series: two batches, a tie, a missed test, an exemption and an approved regrade")
    void rankedSeries() {
        User asha = newStudent("Asha", course, morning);
        User bala = newStudent("Bala", course, morning);
        User chitra = newStudent("Chitra", course, evening);
        User dev = newStudent("Dev", course, evening);
        User esha = newStudent("Esha", course, evening);

        Question a1 = choice(course, "T1 Q1", "Lists", "a");
        Question a2 = choice(course, "T1 Q2", "Loops", "a");
        Question b1 = choice(course, "T2 Q1", "Lists", "a");
        Question b2 = choice(course, "T2 Q2", "Loops", "a");
        TestSeries s = series(course, null, "Ranked series");
        Assessment t1 = test(s, "Test 1", "STANDARD", Paper.Config.empty(), List.of(a1, a2), 0);
        Assessment t2 = test(s, "Test 2", "STANDARD", Paper.Config.empty(), List.of(b1, b2), 0);

        // Test 1: Asha 8/8, Bala 4/8, Chitra 4/8, Dev 8/8. Esha misses it.
        sit(asha, t1, List.of(pick(a1, 1, "a"), pick(a2, 1, "a")));
        sit(bala, t1, List.of(pick(a1, 1, "a"), pick(a2, 1, "b")));
        sit(chitra, t1, List.of(pick(a1, 1, "a"), pick(a2, 1, "c")));
        sit(dev, t1, List.of(pick(a1, 1, "a"), pick(a2, 1, "a")));
        // Test 2: Asha 4/8, Bala 8/8, Chitra 4/8 (she picks "c" on Q2), Esha 8/8. Dev is excused.
        sit(asha, t2, List.of(pick(b1, 1, "a"), pick(b2, 1, "b")));
        sit(bala, t2, List.of(pick(b1, 1, "a"), pick(b2, 1, "a")));
        Attempt chitraT2 = sit(chitra, t2, List.of(pick(b1, 1, "a"), pick(b2, 1, "c")));
        sit(esha, t2, List.of(pick(b1, 1, "a"), pick(b2, 1, "a")));
        exemptions.save(Exemption.builder().id(UUID.randomUUID().toString()).testId(t2.getId()).userId(dev.getId())
                .reason("Hospital appointment, letter on file").createdById(staffId).createdAt(clock.instant()).build());

        // Nothing is visible while the tests are open.
        List<Assessment> both = List.of(t1, t2);
        assertFalse(leaderboards.forTests(both, course.getId(), null, asha.getId(), null).released());

        operations.close(t1.getId());
        operations.release(t1.getId());
        Leaderboards.Board afterOne = leaderboards.forTests(reload(both), course.getId(), null, asha.getId(), null);
        assertTrue(afterOne.released());
        assertTrue(afterOne.provisional(), "test 2 is still to come");

        operations.close(t2.getId());
        operations.release(t2.getId());
        both = reload(both);

        // Test 1 on its own: 1, 1, 3, 3 with Esha absent from it.
        Leaderboards.Board test1 = leaderboards.forTest(both.get(0), null, null);
        assertEquals(4, test1.participants());
        assertEquals(List.of(1, 1, 3, 3), test1.top().stream().map(Leaderboards.Row::rank).toList());

        // Series: Dev 100 (test 2 excused), Asha 75, Bala 75, Chitra 50, Esha 50 (missed test 1 = 0).
        Leaderboards.Board board = leaderboards.forTests(both, course.getId(), null, null, null);
        assertFalse(board.provisional());
        Map<String, Leaderboards.Row> byName = board.top().stream().collect(Collectors.toMap(Leaderboards.Row::name, r -> r));
        assertEquals(1, byName.get("Dev").rank());
        assertEquals(100.0, byName.get("Dev").score());
        assertEquals(1, byName.get("Dev").exempt());
        assertEquals(2, byName.get("Asha").rank());
        assertEquals(2, byName.get("Bala").rank());
        assertEquals(75.0, byName.get("Bala").score());
        assertEquals(4, byName.get("Chitra").rank(), "1, 2, 2, 4: the rank after a tie is skipped");
        assertEquals(4, byName.get("Esha").rank());
        assertEquals(1, byName.get("Esha").missed());
        assertEquals(50.0, byName.get("Esha").score());

        // The same series inside the evening batch only.
        Leaderboards.Board eveningBoard = leaderboards.forTests(both, course.getId(), null, null, evening.getId());
        assertEquals(3, eveningBoard.participants());
        Map<String, Integer> eveningRanks = eveningBoard.top().stream()
                .collect(Collectors.toMap(Leaderboards.Row::name, Leaderboards.Row::rank));
        assertEquals(Map.of("Dev", 1, "Chitra", 2, "Esha", 2), eveningRanks);

        // A student sees peers by alias and themselves by name, even outside the top rows.
        Leaderboards.Board ashasView = leaderboards.forTests(both, course.getId(), null, asha.getId(), null);
        assertEquals("You", ashasView.me().name());
        assertTrue(ashasView.top().stream().filter(r -> !r.me()).allMatch(r -> r.name().startsWith("Learner-")));

        // Approved regrade: test 2 question 2 was keyed wrong; "c" is right as well.
        int moved = attemptService.regradeQuestion(t2.getId(), b2.getId(),
                new Paper.Key(List.of("c"), null, null, null, null, "Key corrected", null, null),
                "The key was wrong: option C is the correct answer", staffId);
        assertEquals(3, moved, "Chitra gains; Bala and Esha, who picked the old key, lose it; Asha was wrong either way");

        Leaderboards.Board after = leaderboards.forTests(both, course.getId(), null, null, null);
        Map<String, Leaderboards.Row> afterByName = after.top().stream().collect(Collectors.toMap(Leaderboards.Row::name, r -> r));
        assertEquals(75.0, afterByName.get("Chitra").score(), "4/8 and now 8/8");
        assertEquals(50.0, afterByName.get("Bala").score(), "4/8 and now 4/8");
        assertEquals(2, afterByName.get("Chitra").rank());
        assertEquals(4, afterByName.get("Bala").rank());
        assertEquals(25.0, afterByName.get("Esha").score(), "a miss and now 4/8");
        assertEquals(5, afterByName.get("Esha").rank());

        // The change is on the record, with its reason, and the student can see it.
        var history = changes.findByAttemptIdOrderByAtAsc(chitraT2.getId());
        assertEquals(1, history.size());
        assertEquals("REGRADE", history.get(0).getKind());
        assertEquals(4.0, history.get(0).getOldScore());
        assertEquals(8.0, history.get(0).getNewScore());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> shown = (List<Map<String, Object>>) views.result(chitra, chitraT2.getId()).get("history");
        assertEquals(1, shown.size());
        assertTrue(String.valueOf(shown.get(0).get("reason")).contains("option C"));
    }

    @Test
    @DisplayName("the first attempt is the one ranked; a voided attempt frees the student to sit again")
    void firstAttemptAndVoid() {
        User asha = newStudent("Asha", course, morning);
        Question q1 = choice(course, "Retake", "Lists", "a");
        TestSeries s = series(course, null, "Retakes");
        Paper.Config config = Paper.Config.empty();
        List<Paper.Item> items = List.of(new Paper.Item(q1.getId(), 4.0, 0.0, null));
        Paper.Config withItems = new Paper.Config(null, null, null, 40.0, "FIRST", false, false, 3, false, true, true,
                List.of(new Paper.Section("s1", "A", null, true, items)));
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(s.getId(), "Two tries", "TOPIC_QUIZ", "STANDARD",
                null, clock.instant().plusSeconds(7200), 600, 2, null, 1.0, true, false, withItems), staffId);
        builder.publish(t.getId());

        Attempt first = sit(asha, t, List.of(pick(q1, 1, "b")));
        Attempt second = sit(asha, t, List.of(pick(q1, 1, "a")));
        assertEquals(0.0, first.getScore());
        assertEquals(4.0, second.getScore());
        List<Attempt> mine = attempts.findByTestIdAndUserIdOrderByAttemptNumberAsc(t.getId(), asha.getId());
        assertEquals(first.getId(), leaderboards.rankedAttempt(t, mine).getId());

        attemptService.voidAttempt(first.getId());
        mine = attempts.findByTestIdAndUserIdOrderByAttemptNumberAsc(t.getId(), asha.getId());
        assertEquals(second.getId(), leaderboards.rankedAttempt(t, mine).getId());
        assertEquals("AVAILABLE", views.testDetails(asha, t.getId()).get("state"), "one of the two attempts is free again");
        assertNotNull(config);
    }

    @Test
    @DisplayName("a student signs in with their mobile number; a second login for the same lead is refused")
    void accounts() {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName("Farah")
                .mobileNumber("+91 98220 " + String.format("%05d", phoneCounter++ % 100000)).stage(Stage.ENROLLED)
                .courseId(course.getId()).build());
        StudentAccounts.Created created = accounts.createFromLead(lead.getId(), null, staffId);
        assertEquals(Role.STUDENT, created.user().role());
        assertEquals(10, created.oneTimePassword().length());
        assertTrue(created.profile().getMustChangePassword());
        assertTrue(created.profile().getAlias().startsWith("Learner-"));

        String typed = lead.getMobileNumber();
        assertEquals(created.user().getEmail(), accounts.resolveLogin(typed).orElseThrow());
        assertEquals(created.user().getEmail(), accounts.resolveLogin("0" + created.profile().getPhone()).orElseThrow());
        assertTrue(accounts.resolveLogin("9999900000").isEmpty());

        assertEquals(409, assertThrows(ResponseStatusException.class,
                () -> accounts.createFromLead(lead.getId(), null, staffId)).getStatusCode().value());

        accounts.changeOwnPassword(created.user(), created.oneTimePassword(), "a-new-password");
        assertThrows(ResponseStatusException.class,
                () -> accounts.changeOwnPassword(users.findById(created.user().getId()).orElseThrow(), "wrong", "another-password"));
    }

    private List<Assessment> reload(List<Assessment> tests) {
        return tests.stream().map(t -> builder.requireTest(t.getId())).toList();
    }
}
