package com.devanshedutech.portal;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Accommodation;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.IntegrityEvent;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.PortalNotice;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.StaffScope;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AccommodationRepository;
import com.devanshedutech.portal.repo.IntegrityEventRepository;
import com.devanshedutech.portal.repo.PortalNoticeRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.StaffScopeRepository;
import com.devanshedutech.portal.service.Analytics;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.Json;
import com.devanshedutech.portal.service.Leaderboards;
import com.devanshedutech.portal.service.Notifier;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.QuestionImport;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentExtras;
import com.devanshedutech.portal.service.StudentViews;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.portal.service.TestOperations;
import com.devanshedutech.portal.web.StaffInsightsController;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 4 against a real database: section timers, approved adjustments, notices that are
 * sent once, review requests, analytics, the spreadsheet export and the question import.
 */
@SpringBootTest(properties = "app.portal.enabled=true")
class PortalPhase4Test {

    static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2027-02-10T04:30:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    @Autowired PortalAccess access;
    @Autowired StudentAccounts accounts;
    @Autowired TestBuilder builder;
    @Autowired TestOperations operations;
    @Autowired Leaderboards leaderboards;
    @Autowired AttemptService attemptService;
    @Autowired StudentViews views;
    @Autowired StudentExtras extras;
    @Autowired Notifier notifier;
    @Autowired Analytics analytics;
    @Autowired QuestionImport importer;
    @Autowired StaffInsightsController staffApi;
    @Autowired CourseRepository courses;
    @Autowired BatchRepository batches;
    @Autowired LeadRepository leads;
    @Autowired UserRepository users;
    @Autowired PortalNoticeRepository notices;
    @Autowired AccommodationRepository accommodations;
    @Autowired IntegrityEventRepository events;
    @Autowired QuestionRepository questions;
    @Autowired StaffScopeRepository scopes;

    final MovableClock clock = new MovableClock();
    Course course;
    Batch morning;
    String staffId = "staff-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        access.setClock(clock);
        String id = UUID.randomUUID().toString();
        course = courses.save(Course.builder().id(id).name("Python " + id.substring(0, 6)).slug("c-" + id).build());
        morning = batches.save(Batch.builder().id(UUID.randomUUID().toString()).courseId(course.getId()).courseName(course.getName())
                .name("Morning").startDate(LocalDate.of(2027, 1, 1)).status("OPEN").build());
    }

    @AfterEach
    void restore() {
        access.setClock(Clock.systemUTC());
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ fixtures

    static long phoneCounter = 7100000000L + (System.nanoTime() % 100000000L);

    User newStudent(String name) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name)
                .mobileNumber(String.valueOf(phoneCounter++)).stage(Stage.ENROLLED).courseId(course.getId()).build());
        StudentAccounts.Created created = accounts.createFromLead(lead.getId(), null, staffId);
        accounts.enrol(created.user().getId(), course.getId(), morning.getId(), "PAID", "ACTIVE", null, staffId);
        return created.user();
    }

    Question choice(String title, String topic, String correct, String hint) {
        return builder.saveQuestion(null, new TestBuilder.QuestionInput(course.getId(), "SINGLE_CHOICE", title, "Basics", topic, null,
                "EASY", "ACTIVE",
                new Paper.Body("Pick one: " + title, List.of(new Paper.Option("a", "A"), new Paper.Option("b", "B"),
                        new Paper.Option("c", "C")), null, null, null, null),
                new Paper.Key(List.of(correct), null, null, null, null, "Because " + correct, hint, null), 4.0), staffId);
    }

    TestSeries series(String title) {
        return builder.saveSeries(null, new TestBuilder.SeriesInput(course.getId(), null, title, null, "Basics", null, null, "DRAFT"), staffId);
    }

    Assessment test(String title, String policy, List<Paper.Section> sections, Instant opens, Instant closes) {
        Paper.Config e = Paper.Config.empty();
        Paper.Config config = new Paper.Config(e.syllabus(), e.allowedTools(), e.integrityRules(), e.passPercent(), e.rankingPolicy(),
                e.shuffleQuestions(), e.shuffleOptions(), e.strikeThreshold(), e.autoSubmitOnStrikes(), e.showSolutions(),
                e.floorAtZero(), sections);
        Assessment t = builder.saveTest(null, new TestBuilder.TestInput(series("S " + title).getId(), title, "TOPIC_QUIZ", policy,
                opens, closes, 1800, 1, null, 1.0, true, false, config), staffId);
        return builder.publish(t.getId());
    }

    Assessment openTest(String title, String policy, List<Paper.Section> sections) {
        return test(title, policy, sections, clock.instant().minusSeconds(60), clock.instant().plusSeconds(6 * 3600));
    }

    static Paper.Section section(String id, Integer limit, Question... qs) {
        return new Paper.Section(id, "Section " + id, limit, true,
                java.util.Arrays.stream(qs).map(q -> new Paper.Item(q.getId(), 4.0, 0.0, null)).toList());
    }

    static AttemptService.SaveItem pick(Question q, int revision, String option) {
        return new AttemptService.SaveItem(q.getId(), revision, new Paper.Response(List.of(option), null, null), false, true);
    }

    Attempt sit(User student, Assessment t, AttemptService.SaveItem... answers) {
        Attempt a = attemptService.start(student, t.getId(), false).attempt();
        if (answers.length > 0) attemptService.save(student, a.getId(), a.getLeaseId(), List.of(answers));
        return attemptService.submit(student, a.getId(), a.getLeaseId());
    }

    List<PortalNotice> noticesOf(User u, String kind) {
        return notices.findTop20ByUserIdOrderByCreatedAtDesc(u.getId()).stream().filter(n -> kind.equals(n.getKind())).toList();
    }

    Authentication staff(Role role) {
        User u = User.builder().id(UUID.randomUUID().toString()).email(UUID.randomUUID() + "@staff.test").displayName("Staff").active(true).build();
        u.setRole(role);
        users.save(u);
        var principal = new org.springframework.security.core.userdetails.User(u.getEmail(), "x", List.of());
        Authentication auth = new UsernamePasswordAuthenticationToken(principal, null, List.of(
                new SimpleGrantedAuthority("PERM_ASSESSMENT_VIEW"), new SimpleGrantedAuthority("PERM_ASSESSMENT_GRADE"),
                new SimpleGrantedAuthority("PERM_ASSESSMENT_MANAGE")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        return auth;
    }

    // ------------------------------------------------------------------ section timers

    @Test
    @DisplayName("a section with its own limit locks on the server's clock; time per section is measured")
    void sectionTimers() {
        User asha = newStudent("Asha");
        Question q1 = choice("Lists", "Lists", "b", null);
        Question q2 = choice("Loops", "Loops", "a", null);
        Assessment t = openTest("Timed", "STANDARD", List.of(section("A", 300, q1), section("B", null, q2)));
        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        String lease = a.getLeaseId();

        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> before = (Map<String, Map<String, Object>>) (Map<?, ?>) views.paper(a).get("sectionTimers");
        assertEquals(300, before.get("A").get("limitSeconds"));
        assertNull(before.get("A").get("closesAt"), "the clock starts when the section is opened, not before");
        assertFalse(before.containsKey("B"), "a section without a limit has no timer");

        Instant opened = clock.instant();
        Map<String, Object> view = attemptService.focus(asha, a.getId(), lease, "A");
        assertEquals(opened.plusSeconds(300), ((Map<?, ?>) view.get("A")).get("closesAt"));
        clock.advance(Duration.ofSeconds(100));
        assertTrue(attemptService.save(asha, a.getId(), lease, List.of(pick(q1, 1, "a"))).get(0).accepted());

        attemptService.focus(asha, a.getId(), lease, "B");
        clock.advance(Duration.ofSeconds(250));
        // Going back does not restart the section's clock.
        Map<String, Object> later = attemptService.focus(asha, a.getId(), lease, "A");
        assertEquals(opened.plusSeconds(300), ((Map<?, ?>) later.get("A")).get("closesAt"));
        assertEquals(true, ((Map<?, ?>) later.get("A")).get("locked"));

        // The section's time is up: its answer is kept as it was, the other section still saves.
        var saved = attemptService.save(asha, a.getId(), lease, List.of(pick(q1, 2, "b"), pick(q2, 1, "a")));
        assertFalse(saved.get(0).accepted());
        assertEquals(List.of("a"), saved.get(0).response().selected());
        assertTrue(saved.get(1).accepted());

        clock.advance(Duration.ofSeconds(50));
        Attempt done = attemptService.submit(asha, a.getId(), lease);
        Map<String, Long> spent = attemptService.timePerSection(done);
        assertEquals(150L, spent.get("A"), "100 s the first time and 50 s after coming back");
        assertEquals(250L, spent.get("B"));
        assertEquals(4.0, done.getScore(), "only the answer saved in time counts for section A");

        PortalProblem missing = assertThrows(PortalProblem.class, () -> attemptService.focus(asha, a.getId(), lease, "Z"));
        assertEquals("FINISHED", missing.code(), "a finished attempt takes no more moves");
    }

    // ------------------------------------------------------------------ approved adjustments

    @Test
    @DisplayName("an approved adjustment adds its share of time and allows the clipboard, for that student only")
    void accommodation() {
        User asha = newStudent("Asha");
        User bala = newStudent("Bala");
        Question q1 = choice("Lists", "Lists", "b", null);
        Assessment t = openTest("Adjusted", "STRICT", List.of(section("A", null, q1)));

        Authentication admin = staff(Role.ADMIN);
        staffApi.setAccommodation(asha.getId(), new StaffInsightsController.AccommodationRequest(25, true, "Doctor's note"), admin, new MockHttpServletRequest());
        assertEquals(25, staffApi.accommodation(asha.getId(), admin).get("extraTimePercent"));
        assertThrows(ResponseStatusException.class, () -> staffApi.setAccommodation(asha.getId(),
                new StaffInsightsController.AccommodationRequest(250, false, null), admin, new MockHttpServletRequest()));

        Instant start = clock.instant();
        Attempt mine = attemptService.start(asha, t.getId(), false).attempt();
        Attempt theirs = attemptService.start(bala, t.getId(), false).attempt();
        assertEquals(start.plusSeconds(1800 + 450), mine.getDeadlineAt());
        assertEquals(450, mine.getExtraSeconds());
        assertEquals(start.plusSeconds(1800), theirs.getDeadlineAt());
        assertEquals(true, views.paper(mine).get("clipboardAllowed"));
        assertEquals(false, views.paper(theirs).get("clipboardAllowed"));

        // Setting it back to nothing removes it.
        staffApi.setAccommodation(asha.getId(), new StaffInsightsController.AccommodationRequest(0, false, null), admin, new MockHttpServletRequest());
        assertTrue(accommodations.findByUserId(asha.getId()).isEmpty());

        // An instructor reaches only students in a course they teach.
        Authentication outsider = staff(Role.INSTRUCTOR);
        ResponseStatusException denied = assertThrows(ResponseStatusException.class, () -> staffApi.accommodation(asha.getId(), outsider));
        assertEquals(403, denied.getStatusCode().value());
    }

    // ------------------------------------------------------------------ notices

    @Test
    @DisplayName("receipt, results and reminders are each sent once, however often the job runs")
    void noticesAreSentOnce() {
        User asha = newStudent("Asha");
        User bala = newStudent("Bala");
        Question q1 = choice("Lists", "Lists", "b", null);
        Assessment t = openTest("Notified", "STANDARD", List.of(section("A", null, q1)));

        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        List<PortalNotice> receipts = noticesOf(asha, "RECEIPT");
        assertEquals(1, receipts.size(), "a second press of submit does not send a second receipt");
        assertTrue(receipts.get(0).getBody().contains(attemptService.requireOwn(asha, a.getId()).getReceiptId()));

        operations.close(t.getId());
        operations.release(t.getId());
        operations.unrelease(t.getId());
        operations.release(t.getId());
        assertEquals(1, noticesOf(asha, "RESULT_RELEASED").size(), "pulling results back and releasing again does not notify twice");
        assertEquals(0, noticesOf(bala, "RESULT_RELEASED").size(), "a student who did not sit it has no result to be told about");

        // A test that opens tomorrow, and one that closes in two hours.
        Question q2 = choice("Loops", "Loops", "a", null);
        Assessment tomorrow = test("Tomorrow", "STANDARD", List.of(section("A", null, q2)),
                clock.instant().plus(Duration.ofHours(12)), clock.instant().plus(Duration.ofHours(20)));
        Assessment closing = test("Closing", "STANDARD", List.of(section("A", null, q2)),
                clock.instant().minus(Duration.ofHours(5)), clock.instant().plus(Duration.ofHours(2)));
        sit(asha, closing, pick(q2, 1, "a"));
        notifier.remind();
        notifier.remind();
        assertEquals(1, noticesOf(asha, "TEST_OPENS").stream().filter(n -> n.getLink().endsWith(tomorrow.getId())).count());
        assertEquals(1, noticesOf(bala, "TEST_OPENS").stream().filter(n -> n.getLink().endsWith(tomorrow.getId())).count());
        assertEquals(1, noticesOf(bala, "TEST_CLOSING").size(), "Bala has not taken it and is reminded once");
        assertEquals(0, noticesOf(asha, "TEST_CLOSING").size(), "Asha already took it");

        Map<String, Object> inbox = extras.notices(bala);
        assertEquals(2L, inbox.get("unread"));
        extras.markNoticesRead(bala);
        assertEquals(0L, extras.notices(bala).get("unread"));
    }

    @Test
    @DisplayName("integrity events older than the retention period are deleted; recent ones stay")
    void retention() {
        String attempt = UUID.randomUUID().toString();
        Instant now = clock.instant();
        events.save(IntegrityEvent.builder().id(UUID.randomUUID().toString()).attemptId(attempt).type("VISIBILITY_HIDDEN")
                .category("INTEGRITY").serverAt(now.minus(Duration.ofDays(400))).lastAt(now.minus(Duration.ofDays(400))).merged(1).build());
        events.save(IntegrityEvent.builder().id(UUID.randomUUID().toString()).attemptId(attempt).type("VISIBILITY_HIDDEN")
                .category("INTEGRITY").serverAt(now.minus(Duration.ofDays(10))).lastAt(now.minus(Duration.ofDays(10))).merged(1).build());
        notifier.retention();
        List<IntegrityEvent> left = events.findAll().stream().filter(e -> attempt.equals(e.getAttemptId())).toList();
        assertEquals(1, left.size());
        assertTrue(left.get(0).getServerAt().isAfter(now.minus(Duration.ofDays(180))));
    }

    // ------------------------------------------------------------------ review requests

    @Test
    @DisplayName("a student asks for a review after results; staff reply once; the student is told and sees the reply")
    void reviewRequests() {
        User asha = newStudent("Asha");
        Question q1 = choice("Lists", "Lists", "b", null);
        Assessment t = openTest("Reviewed", "STANDARD", List.of(section("A", null, q1)));
        Attempt a = sit(asha, t, pick(q1, 1, "a"));

        PortalProblem early = assertThrows(PortalProblem.class, () -> extras.askReview(asha, a.getId(), q1.getId(), "I think option a is also right."));
        assertEquals("NOT_AVAILABLE", early.code());
        operations.close(t.getId());
        operations.release(t.getId());

        assertEquals("INVALID", assertThrows(PortalProblem.class, () -> extras.askReview(asha, a.getId(), q1.getId(), "why")).code());
        assertEquals("NOT_FOUND", assertThrows(PortalProblem.class, () -> extras.askReview(asha, a.getId(), "nope", "Please look at this again.")).code());
        String id = (String) extras.askReview(asha, a.getId(), q1.getId(), "I think option a is also right.").get("id");
        assertEquals("LIMIT", assertThrows(PortalProblem.class, () -> extras.askReview(asha, a.getId(), q1.getId(), "Asking the same thing again.")).code());

        // Another student cannot ask about, or see, this attempt.
        User bala = newStudent("Bala");
        assertThrows(RuntimeException.class, () -> extras.askReview(bala, a.getId(), q1.getId(), "Not my attempt at all."));

        // An instructor of another course does not see it and cannot answer it.
        Authentication outsider = staff(Role.INSTRUCTOR);
        assertTrue(staffApi.reviewRequests("OPEN", outsider).stream().noneMatch(r -> id.equals(r.get("id"))));
        assertThrows(ResponseStatusException.class, () -> staffApi.resolve(id,
                new StaffInsightsController.ResolveRequest(true, "ok"), outsider, new MockHttpServletRequest()));

        Authentication admin = staff(Role.ADMIN);
        Map<String, Object> open = staffApi.reviewRequests("OPEN", admin).stream().filter(r -> id.equals(r.get("id"))).findFirst().orElseThrow();
        assertEquals("Lists", open.get("question"));
        assertThrows(ResponseStatusException.class, () -> staffApi.resolve(id,
                new StaffInsightsController.ResolveRequest(false, " "), admin, new MockHttpServletRequest()), "a reply is required");
        staffApi.resolve(id, new StaffInsightsController.ResolveRequest(false, "Option a misses the last item."), admin, new MockHttpServletRequest());
        assertThrows(ResponseStatusException.class, () -> staffApi.resolve(id,
                new StaffInsightsController.ResolveRequest(true, "Changed my mind"), admin, new MockHttpServletRequest()), "answered once");

        assertEquals(1, noticesOf(asha, "REVIEW_REPLY").size());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> shown = (List<Map<String, Object>>) views.result(asha, a.getId()).get("reviews");
        assertEquals("DECLINED", shown.get(0).get("status"));
        assertEquals("Option a misses the last item.", shown.get(0).get("reply"));
        assertEquals(0.0, attemptService.requireOwn(asha, a.getId()).getScore(), "answering a request never moves a mark by itself");
    }

    // ------------------------------------------------------------------ practice extras

    @Test
    @DisplayName("hints exist in practice only and never travel with the paper; bookmarks and mistakes make the review list")
    void practiceExtras() {
        User asha = newStudent("Asha");
        Question q1 = choice("Lists", "Lists", "b", "Count from zero.");
        Question q2 = choice("Loops", "Loops", "a", null);
        Assessment practice = openTest("Practice", "PRACTICE", List.of(section("A", null, q1, q2)));
        Attempt a = attemptService.start(asha, practice.getId(), false).attempt();

        Map<String, Object> paper = views.paper(a);
        assertEquals(List.of(q1.getId()), paper.get("hints"));
        assertFalse(Json.write(paper).contains("Count from zero."), "the hint text is fetched only when asked for");
        assertEquals("Count from zero.", extras.hint(asha, a.getId(), a.getLeaseId(), q1.getId()).get("hint"));
        assertNull(extras.hint(asha, a.getId(), a.getLeaseId(), q2.getId()).get("hint"));

        extras.setBookmark(asha, a.getId(), q2.getId(), true);
        extras.setBookmark(asha, a.getId(), q2.getId(), true);
        assertEquals(java.util.Set.of(q2.getId()), extras.bookmarked(asha.getId()));
        assertThrows(PortalProblem.class, () -> extras.setBookmark(asha, a.getId(), "not-on-paper", true));

        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(pick(q1, 1, "c"), pick(q2, 1, "a")));
        attemptService.submit(asha, a.getId(), a.getLeaseId());
        Map<String, Object> list = extras.reviewList(asha);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mistakes = (List<Map<String, Object>>) list.get("mistakes");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> marked = (List<Map<String, Object>>) list.get("bookmarks");
        assertEquals(List.of(q1.getId()), mistakes.stream().map(m -> m.get("questionId")).toList());
        assertEquals("WRONG", mistakes.get(0).get("outcome"));
        assertEquals(List.of(q2.getId()), marked.stream().map(m -> m.get("questionId")).toList());
        extras.setBookmark(asha, a.getId(), q2.getId(), false);
        assertTrue(extras.bookmarked(asha.getId()).isEmpty());

        // In a real test there is no hint, and a held-back result does not feed the review list.
        Assessment exam = openTest("Exam", "STANDARD", List.of(section("A", null, q1)));
        Attempt b = attemptService.start(asha, exam.getId(), false).attempt();
        assertEquals(List.of(), views.paper(b).get("hints"));
        assertEquals("NOT_AVAILABLE", assertThrows(PortalProblem.class, () -> extras.hint(asha, b.getId(), b.getLeaseId(), q1.getId())).code());
        attemptService.save(asha, b.getId(), b.getLeaseId(), List.of(pick(q1, 1, "a")));
        attemptService.submit(asha, b.getId(), b.getLeaseId());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> again = (List<Map<String, Object>>) extras.reviewList(asha).get("mistakes");
        assertTrue(again.stream().noneMatch(m -> b.getId().equals(m.get("attemptId"))), "results not released yet");
    }

    // ------------------------------------------------------------------ analytics and export

    @Test
    @DisplayName("analytics add up, the hardest question comes first, and the export cannot run formulas")
    void analyticsAndExport() {
        User asha = newStudent("Asha");
        User bala = newStudent("Bala");
        User evil = newStudent("=HYPERLINK(\"http://x\",\"open\")");
        User absent = newStudent("Dev");
        Question easy = choice("Lists", "Lists", "b", null);
        Question hard = choice("Loops", "Loops", "a", null);
        Assessment t = openTest("Measured", "STANDARD", List.of(section("A", null, easy, hard)));
        sit(asha, t, pick(easy, 1, "b"), pick(hard, 1, "a"));     // 8 of 8
        sit(bala, t, pick(easy, 1, "b"), pick(hard, 1, "c"));     // 4 of 8
        sit(evil, t, pick(easy, 1, "b"));                         // 4 of 8, one skipped
        operations.close(t.getId());
        operations.release(t.getId());

        Map<String, Object> view = analytics.forTest(t);
        assertEquals(4, view.get("eligible"));
        assertEquals(3L, view.get("submitted"));
        assertEquals(75.0, view.get("completion"));
        assertEquals(66.67, view.get("average"));
        assertEquals(50.0, view.get("median"));
        assertEquals(100.0, view.get("highest"));
        assertEquals(100.0, view.get("passRate"), "the default pass mark is 40 percent");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> qs = (List<Map<String, Object>>) view.get("questions");
        assertEquals(hard.getId(), qs.get(0).get("id"), "hardest first");
        assertEquals(33.33, qs.get(0).get("average"));
        assertEquals(1, qs.get(0).get("skipped"));
        assertEquals(100.0, qs.get(1).get("average"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> topics = (List<Map<String, Object>>) view.get("topics");
        assertEquals("Loops", topics.get(0).get("topic"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) view.get("distribution");
        assertEquals(3, buckets.stream().mapToInt(b -> (Integer) b.get("count")).sum());
        assertEquals(2, buckets.get(5).get("count"));
        assertEquals(1, buckets.get(9).get("count"));

        assertEquals(List.of("Dev"), analytics.notStarted(t, null).stream().map(m -> m.get("name")).toList());

        String csv = analytics.exportCsv(t, null);
        String[] lines = csv.strip().split("\r?\n");
        assertEquals(4, lines.length, "a header and one line per student who sat it");
        assertTrue(lines[0].startsWith("Student,Mobile,Batch,Status,Score"));
        assertTrue(lines[1].startsWith("Asha,"), "best score first");
        assertTrue(lines[1].contains(",GRADED,8.0,8.0,100.0,yes,1,"));
        assertTrue(csv.contains("\"'=HYPERLINK("), "a name that looks like a formula is written as text");
        assertFalse(csv.contains(",=HYPERLINK") || csv.contains("\n=HYPERLINK"));
        assertFalse(csv.contains("Dev"));
    }

    // ------------------------------------------------------------------ question import

    @Test
    @DisplayName("a question file is checked row by row; the preview saves nothing and bad rows are never saved")
    void questionImport() {
        String csv = String.join("\n",
                "Type,Title,Topic,Difficulty,Marks,Prompt,Option A,Option B,Option C,Correct,Tolerance,Accepted,Explanation",
                "single choice,Mutable type,Lists,easy,2,\"Which of these, if any, is mutable?\",tuple,list,str,b,,,Lists can change",
                "numeric,Half of seven,Arithmetic,easy,1,What is 7 / 2?,,,,3.5,0.01,,",
                "short answer,Keyword,Functions,medium,1,Which keyword defines a function?,,,,,,def|Def,",
                "essay,Bad type,Lists,easy,1,Explain lists,,,,,,,",
                "single choice,No answer,Lists,easy,1,Pick one,yes,no,,,,,",
                "numeric,Not a number,Arithmetic,hard,1,What is 2 + 2?,,,,four,,,",
                ",,,,,,,,,,,,");
        long before = questions.count();
        QuestionImport.Result preview = importer.run(course.getId(), csv, false, staffId);
        assertEquals(6, preview.total(), "the empty line is ignored");
        assertEquals(3, preview.ready());
        assertEquals(0, preview.saved());
        assertEquals(before, questions.count(), "a preview saves nothing");
        assertEquals(5, preview.rows().get(3).line());
        assertTrue(preview.rows().get(3).problems().get(0).contains("Unknown type"));
        assertFalse(preview.rows().get(4).problems().isEmpty());
        assertTrue(preview.rows().get(5).problems().stream().anyMatch(p -> p.contains("must be a number")));

        QuestionImport.Result done = importer.run(course.getId(), csv, true, staffId);
        assertEquals(3, done.saved());
        assertEquals(before + 3, questions.count());
        Question mutable = questions.findAll().stream().filter(q -> "Mutable type".equals(q.getTitle()) && course.getId().equals(q.getCourseId())).findFirst().orElseThrow();
        assertEquals(2.0, mutable.getDefaultMarks());
        assertEquals(List.of("b"), Json.read(mutable.getAnswerKey(), Paper.Key.class).correct());
        assertEquals("Which of these, if any, is mutable?", Json.read(mutable.getBody(), Paper.Body.class).prompt());

        assertThrows(ResponseStatusException.class, () -> importer.run(course.getId(), "title,topic\nA,B", false, staffId), "no type or prompt column");

        // Through the API an instructor can import only into a course they teach.
        Authentication outsider = staff(Role.INSTRUCTOR);
        assertThrows(ResponseStatusException.class, () -> staffApi.importQuestions(
                new StaffInsightsController.ImportRequest(course.getId(), csv, true), outsider, new MockHttpServletRequest()));
        assertEquals(before + 3, questions.count());
    }

    // ------------------------------------------------------------------ profile and sample tests

    @Autowired com.devanshedutech.portal.service.SampleContent samples;

    @Test
    @DisplayName("one press adds sample tests a student can sit; the profile shows who they are and only released scores")
    void sampleTestsAndProfile() {
        User asha = newStudent("Asha");
        assertEquals("NONE", samples.state(course.getId()));
        List<String> made = samples.add(course.getId(), staffId);
        assertTrue(made.size() >= 2, "a practice set and a quiz, plus a lab when a runner is there");
        assertEquals("SHOWN", samples.state(course.getId()));
        assertThrows(ResponseStatusException.class, () -> samples.add(course.getId(), staffId), "not added twice");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> practice = (List<Map<String, Object>>) views.dashboard(asha).get("practice");
        assertTrue(practice.stream().anyMatch(t -> "Sample practice: computer basics".equals(t.get("title"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> next = (Map<String, Object>) views.dashboard(asha).get("next");
        assertEquals("Sample quiz: how a real test feels", next.get("title"));

        // Sit the practice: every question right.
        String practiceId = (String) practice.stream().filter(t -> "Sample practice: computer basics".equals(t.get("title"))).findFirst().orElseThrow().get("id");
        Attempt a = attemptService.start(asha, practiceId, false).attempt();
        var qs = attemptService.frozenOf(a).allQuestions();
        attemptService.save(asha, a.getId(), a.getLeaseId(), List.of(
                new AttemptService.SaveItem(qs.get(0).id(), 1, new Paper.Response(List.of("b"), null, null), false, true),
                new AttemptService.SaveItem(qs.get(1).id(), 1, new Paper.Response(List.of("a", "b", "d"), null, null), false, true),
                new AttemptService.SaveItem(qs.get(2).id(), 1, new Paper.Response(null, "8", null), false, true),
                new AttemptService.SaveItem(qs.get(3).id(), 1, new Paper.Response(null, null, "Central Processing Unit"), false, true)));
        assertEquals(9.0, attemptService.submit(asha, a.getId(), a.getLeaseId()).getScore());

        // Sit the quiz: its result is held back, so the profile must not give the score away.
        Attempt quiz = attemptService.start(asha, (String) next.get("id"), false).attempt();
        attemptService.submit(asha, quiz.getId(), quiz.getLeaseId());

        Map<String, Object> profile = extras.profile(asha);
        assertEquals("Asha", profile.get("name"));
        assertNotNull(profile.get("mobile"));
        assertNull(profile.get("email"), "the stand-in address a student never sees is not shown");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> enrolled = (List<Map<String, Object>>) profile.get("courses");
        assertEquals(1, enrolled.size());
        assertEquals("Morning", enrolled.get(0).get("batch"));
        @SuppressWarnings("unchecked")
        Map<String, Object> stats = (Map<String, Object>) profile.get("stats");
        assertEquals(1, stats.get("practice"));
        assertEquals(1, stats.get("tests"));
        assertEquals(1, stats.get("resultsWaiting"));
        assertNull(stats.get("average"), "no released result yet, so no average");

        samples.hide(course.getId(), staffId);
        assertEquals("HIDDEN", samples.state(course.getId()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> after = (List<Map<String, Object>>) views.dashboard(asha).get("practice");
        assertTrue(after.stream().noneMatch(t -> String.valueOf(t.get("title")).startsWith("Sample")), "hidden from students");
        samples.add(course.getId(), staffId);
        assertEquals("SHOWN", samples.state(course.getId()), "adding again brings the same set back rather than a second copy");
    }

    // ------------------------------------------------------------------ leaving the test five times

    @Autowired com.devanshedutech.portal.repo.AttemptRepository attemptRepo;

    @Test
    @DisplayName("leaving the test five times submits it with the saved answers; staff see why, and can allow a retake")
    void fiveLeavesSubmitTheTest() {
        User asha = newStudent("Asha");
        Question q1 = choice("Lists", "Lists", "b", null);
        Question q2 = choice("Loops", "Loops", "a", null);
        Assessment t = openTest("Watched", "STANDARD", List.of(section("A", null, q1, q2)));

        Map<String, Object> details = views.testDetails(asha, t.getId());
        assertEquals(5, details.get("autoSubmitAt"), "the rule is shown before the student starts");
        assertEquals(3, details.get("strikeThreshold"));

        Attempt a = attemptService.start(asha, t.getId(), false).attempt();
        String lease = a.getLeaseId();
        attemptService.save(asha, a.getId(), lease, List.of(pick(q1, 1, "b")));

        // A lost connection and a window that only lost focus never count, however often they happen.
        for (int i = 0; i < 8; i++) {
            attemptService.event(asha, a.getId(), lease, i % 2 == 0 ? "OFFLINE" : "WINDOW_BLUR", 5000L, null);
            clock.advance(Duration.ofSeconds(30));
        }
        assertEquals(0, attemptRepo.findById(a.getId()).orElseThrow().getStrikes());

        String[] expected = {"WARN", "WARN", "FLAGGED", "FLAGGED"};
        for (int i = 0; i < 4; i++) {
            var r = attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", 3000L, null);
            assertEquals(expected[i], r.action(), "leave " + (i + 1));
            assertEquals(i + 1, r.strikes());
            assertEquals(5, r.threshold(), "the student is counted against five");
            assertTrue(r.message().contains((i + 1) + " of 5"));
            if (i == 3) assertTrue(r.message().contains("last warning"), r.message());
            // Several browser events within ten seconds are one incident, not several.
            assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", 500L, null).action());
            clock.advance(Duration.ofSeconds(40));
        }
        assertTrue(attemptRepo.findById(a.getId()).orElseThrow().isInProgress(), "still running after four");
        assertTrue(attemptService.save(asha, a.getId(), lease, List.of(pick(q2, 1, "c"))).get(0).accepted());

        var fifth = attemptService.event(asha, a.getId(), lease, "VISIBILITY_HIDDEN", 2000L, null);
        assertEquals("SUBMITTED", fifth.action());
        Attempt ended = attemptRepo.findById(a.getId()).orElseThrow();
        assertFalse(ended.isInProgress());
        assertEquals("POLICY", ended.getFinalizedBy());
        assertEquals(5, ended.getStrikes());
        assertNotNull(ended.getReceiptId());
        assertEquals(4.0, ended.getScore(), "what was saved is marked: one right, one wrong, nothing thrown away");
        assertEquals("FINISHED", assertThrows(PortalProblem.class,
                () -> attemptService.save(asha, a.getId(), lease, List.of(pick(q2, 2, "a")))).code(), "no more changes");
        assertTrue(events.findAll().stream().anyMatch(e -> a.getId().equals(e.getAttemptId()) && "AUTO_SUBMITTED".equals(e.getType())
                && e.getDetail().contains("5 times")), "the reason is on the attempt's timeline");

        // Staff see it in one list, with the reason, without opening every test.
        Authentication admin = staff(Role.ADMIN);
        Map<String, Object> row = staffApi.attention(admin).stream().filter(m -> a.getId().equals(m.get("attemptId"))).findFirst().orElseThrow();
        assertEquals(true, row.get("endedAutomatically"));
        assertEquals(5, row.get("strikes"));
        assertEquals("Asha", row.get("student"));
        assertTrue(analytics.exportCsv(t, null).contains("Submitted automatically: left the test 5 times"));
        Authentication outsider = staff(Role.INSTRUCTOR);
        assertTrue(staffApi.attention(outsider).stream().noneMatch(m -> a.getId().equals(m.get("attemptId"))), "only for courses they teach");

        // If it was a genuine accident, setting the attempt aside lets the student sit the test again.
        attemptService.voidAttempt(a.getId());
        assertNotEquals(a.getId(), attemptService.start(asha, t.getId(), false).attempt().getId());
        staff(Role.ADMIN);
        assertTrue(staffApi.attention(admin).stream().noneMatch(m -> a.getId().equals(m.get("attemptId"))), "a set-aside attempt leaves the list");
    }

    @Test
    @DisplayName("a test can set its own number, or switch automatic submission off")
    void autoSubmitIsConfigurable() {
        User asha = newStudent("Asha");
        Question q1 = choice("Lists", "Lists", "b", null);
        Paper.Config e = Paper.Config.empty();
        java.util.function.BiFunction<String, Integer, Assessment> make = (title, after) -> {
            Paper.Config config = new Paper.Config(e.syllabus(), e.allowedTools(), e.integrityRules(), e.passPercent(), e.rankingPolicy(),
                    e.shuffleQuestions(), e.shuffleOptions(), 3, false, e.showSolutions(), e.floorAtZero(), List.of(section("A", null, q1)), after);
            return builder.publish(builder.saveTest(null, new TestBuilder.TestInput(series("S " + title).getId(), title, "TOPIC_QUIZ", "STANDARD",
                    clock.instant().minusSeconds(60), clock.instant().plusSeconds(6 * 3600), 1800, 1, null, 1.0, true, false, config), staffId).getId());
        };
        Assessment never = make.apply("Never", 0);
        assertEquals(0, views.testDetails(asha, never.getId()).get("autoSubmitAt"));
        Attempt a = attemptService.start(asha, never.getId(), false).attempt();
        for (int i = 0; i < 9; i++) {
            assertNotEquals("SUBMITTED", attemptService.event(asha, a.getId(), a.getLeaseId(), "VISIBILITY_HIDDEN", null, null).action());
            clock.advance(Duration.ofSeconds(40));
        }
        Attempt still = attemptRepo.findById(a.getId()).orElseThrow();
        assertTrue(still.isInProgress() && Boolean.TRUE.equals(still.getFlaggedForReview()), "flagged for a person, never ended");

        Assessment two = make.apply("Two", 2);
        Attempt b = attemptService.start(asha, two.getId(), false).attempt();
        var once = attemptService.event(asha, b.getId(), b.getLeaseId(), "VISIBILITY_HIDDEN", null, null);
        assertEquals("WARN", once.action());
        assertTrue(once.message().contains("last warning"), "with a limit of two, the first leave is already the last warning");
        clock.advance(Duration.ofSeconds(40));
        assertEquals("SUBMITTED", attemptService.event(asha, b.getId(), b.getLeaseId(), "VISIBILITY_HIDDEN", null, null).action());
        assertThrows(ResponseStatusException.class, () -> make.apply("Silly", 99));
    }

    // ------------------------------------------------------------------ adding a student from one form

    @Test
    @DisplayName("a student is added from one form, without the CRM; they sign in with the mobile or email given")
    void addStudentDirectly() {
        Authentication admin = staff(Role.ADMIN);
        var req = new MockHttpServletRequest();
        String mobile = String.valueOf(phoneCounter++);

        // Email only, password typed by staff, a batch that does not exist yet.
        Map<String, Object> made = staffApi.addStudent(new StaffInsightsController.DirectStudent("  Krishna   W ", null, "Krishna.W@Example.com",
                course.getId(), null, "Evening 2027", "Welcome@123", true), admin, req);
        assertEquals("Krishna W", made.get("name"));
        assertEquals(false, made.get("existing"));
        assertEquals("krishna.w@example.com", made.get("signInWith"));
        assertNull(made.get("oneTimePassword"), "a password staff typed is never sent back");
        assertEquals(true, made.get("mustChangePassword"));
        User krishna = users.findById((String) made.get("userId")).orElseThrow();
        assertEquals(Role.STUDENT, krishna.role());
        assertEquals("krishna.w@example.com", accounts.resolveLogin("KRISHNA.W@example.com").orElseThrow());
        Batch evening = batches.findAll().stream().filter(b -> "Evening 2027".equals(b.getName())).findFirst().orElseThrow();
        assertEquals("RUNNING", evening.getStatus(), "not offered to enquiries as an upcoming intake");
        assertEquals(course.getId(), evening.getCourseId());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> enrolled = (List<Map<String, Object>>) extras.profile(krishna).get("courses");
        assertEquals("Evening 2027", enrolled.get(0).get("batch"));
        assertNull(extras.profile(krishna).get("mobile"));

        // Mobile only, no password: a one-time password is made and shown once. The same batch name is reused.
        Map<String, Object> second = staffApi.addStudent(new StaffInsightsController.DirectStudent("Meera", mobile, null,
                course.getId(), null, "evening 2027", null, null), admin, req);
        assertNotNull(second.get("oneTimePassword"));
        assertEquals(1, batches.findAll().stream().filter(b -> "Evening 2027".equalsIgnoreCase(b.getName())).count());
        assertTrue(accounts.resolveLogin(mobile).isPresent());

        // The same person again, on another course: added to that course, no second login.
        String otherId = UUID.randomUUID().toString();
        Course other = courses.save(Course.builder().id(otherId).name("SQL " + otherId.substring(0, 6)).slug("c-" + otherId).build());
        Map<String, Object> again = staffApi.addStudent(new StaffInsightsController.DirectStudent("Meera", mobile, null,
                other.getId(), null, null, "Ignored@123", null), admin, req);
        assertEquals(true, again.get("existing"));
        assertEquals(second.get("userId"), again.get("userId"));

        // What is refused, and why.
        java.util.function.Function<StaffInsightsController.DirectStudent, String> refused = d ->
                assertThrows(ResponseStatusException.class, () -> staffApi.addStudent(d, admin, req)).getReason();
        assertTrue(refused.apply(new StaffInsightsController.DirectStudent("", "9" + mobile.substring(1), null, course.getId(), null, null, null, null)).contains("name"));
        assertTrue(refused.apply(new StaffInsightsController.DirectStudent("No Contact", null, null, course.getId(), null, null, null, null)).contains("mobile number or an email"));
        assertTrue(refused.apply(new StaffInsightsController.DirectStudent("Short", "12345", null, course.getId(), null, null, null, null)).contains("10 digits"));
        assertTrue(refused.apply(new StaffInsightsController.DirectStudent("Weak", null, "weak@example.com", course.getId(), null, null, "abc", null)).contains("8 characters"));
        User staffUser = users.findAll().stream().filter(u -> u.role() == Role.ADMIN).findFirst().orElseThrow();
        assertTrue(refused.apply(new StaffInsightsController.DirectStudent("Boss", null, staffUser.getEmail(), course.getId(), null, null, null, null)).contains("already belongs"),
                "a member of staff's address can never become a student login");
        assertEquals(Role.ADMIN, users.findById(staffUser.getId()).orElseThrow().role());

        // An instructor can add students only to a course they teach.
        Authentication outsider = staff(Role.INSTRUCTOR);
        assertThrows(ResponseStatusException.class, () -> staffApi.addStudent(
                new StaffInsightsController.DirectStudent("Nope", null, "nope@example.com", course.getId(), null, null, null, null), outsider, req));
    }

    // ------------------------------------------------------------------ opening a closed test again

    @Test
    @DisplayName("a closed exam is opened again: those who missed it write it; those who wrote it need 'everyone' for one more try, and the better mark counts")
    void openedAgain() {
        User asha = newStudent("Asha");
        User bala = newStudent("Bala");
        Question q1 = choice("Lists", "Lists", "b", null);
        Assessment t = openTest("Again", "STANDARD", List.of(section("A", null, q1)));
        Attempt first = sit(asha, t, pick(q1, 1, "a"));                  // wrong: 0 of 4
        assertEquals(0.0, first.getScore());

        assertThrows(ResponseStatusException.class, () -> operations.reopen(t.getId(), clock.instant().plus(Duration.ofDays(1)), false),
                "a test that is still open is not opened again");

        clock.advance(Duration.ofHours(7));                               // its closing time has passed
        assertThrows(RuntimeException.class, () -> attemptService.start(bala, t.getId(), false), "closed: Bala missed it");
        assertThrows(ResponseStatusException.class, () -> operations.reopen(t.getId(), null, false), "an exam needs a closing time");
        assertThrows(ResponseStatusException.class, () -> operations.reopen(t.getId(), clock.instant().minusSeconds(5), false), "not in the past");

        Instant until = clock.instant().plus(Duration.ofDays(1));
        Assessment open = operations.reopen(t.getId(), until, false);
        assertEquals("PUBLISHED", open.getStatus());
        assertEquals(until, open.getClosesAt());
        assertEquals(1, open.getMaxAttempts(), "one try each, as before");
        assertFalse(open.isClosed(clock.instant()));
        assertThrows(RuntimeException.class, () -> attemptService.start(asha, t.getId(), false), "Asha has written it: no second try");
        assertEquals(4.0, sit(bala, t, pick(q1, 1, "b")).getScore(), "Bala, who missed it, writes it now");
        assertEquals(0.0, attemptService.requireOwn(asha, first.getId()).getScore(), "Asha's marks are as they were");

        // Closed with the button this time, then opened for everyone.
        operations.close(t.getId());
        assertThrows(RuntimeException.class, () -> attemptService.start(asha, t.getId(), false));
        Assessment again = operations.reopen(t.getId(), clock.instant().plus(Duration.ofDays(2)), true);
        assertEquals("PUBLISHED", again.getStatus());
        assertNull(again.getClosedAt());
        assertEquals(2, again.getMaxAttempts(), "one more try than anybody has used");
        assertTrue(builder.configOf(again).bestAttempt(), "the better of a student's marks counts");
        assertEquals(1, builder.configOf(again).sectionsOrEmpty().size(), "the paper itself is untouched");

        Attempt second = sit(asha, t, pick(q1, 1, "b"));                 // right: 4 of 4
        assertEquals(4.0, second.getScore());
        Attempt counts = leaderboards.rankedAttempt(again, attemptRepo.findByTestId(t.getId()).stream()
                .filter(a -> a.getUserId().equals(asha.getId())).toList());
        assertEquals(second.getId(), counts.getId(), "the better attempt is the one that is ranked");
        assertThrows(RuntimeException.class, () -> attemptService.start(asha, t.getId(), false), "two tries, both used");
    }
}
