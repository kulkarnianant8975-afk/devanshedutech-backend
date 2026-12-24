package com.devanshedutech.portal;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.PortalNotice;
import com.devanshedutech.portal.model.WorkSubmission;
import com.devanshedutech.portal.model.WorkTask;
import com.devanshedutech.portal.repo.PortalNoticeRepository;
import com.devanshedutech.portal.repo.WorkSubmissionRepository;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.WorkService;
import com.devanshedutech.portal.web.StaffWorkController;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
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

/** Daily tests and assignments: set by staff, handed in by students as text, a link or a file, checked by hand. */
@SpringBootTest(properties = {"app.portal.enabled=true", "app.crm.media-dir=${java.io.tmpdir}/devansh-work-test"})
class WorkTest {

    static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2027-03-10T04:30:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    @Autowired PortalAccess access;
    @Autowired WorkService work;
    @Autowired StudentAccounts accounts;
    @Autowired StaffWorkController staffApi;
    @Autowired CourseRepository courses;
    @Autowired BatchRepository batches;
    @Autowired LeadRepository leads;
    @Autowired UserRepository users;
    @Autowired WorkSubmissionRepository submissions;
    @Autowired PortalNoticeRepository notices;

    final MovableClock clock = new MovableClock();
    Course course;
    Batch morning, evening;
    static long phone = 7400000000L + (System.nanoTime() % 90000000L);

    @BeforeEach
    void setUp() {
        access.setClock(clock);
        course = newCourse("Python");
        morning = batch(course, "Morning");
        evening = batch(course, "Evening");
    }

    @AfterEach
    void restore() {
        access.setClock(Clock.systemUTC());
        SecurityContextHolder.clearContext();
    }

    Course newCourse(String name) {
        String id = UUID.randomUUID().toString();
        return courses.save(Course.builder().id(id).name(name + " " + id.substring(0, 6)).slug("w-" + id).build());
    }

    Batch batch(Course c, String name) {
        return batches.save(Batch.builder().id(UUID.randomUUID().toString()).courseId(c.getId()).courseName(c.getName()).name(name)
                .startDate(LocalDate.of(2027, 1, 1)).status("RUNNING").build());
    }

    User student(String name, Course c, Batch b) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name).mobileNumber(String.valueOf(phone++)).stage(Stage.ENROLLED).courseId(c.getId()).build());
        User u = accounts.createFromLead(lead.getId(), null, "staff").user();
        accounts.enrol(u.getId(), c.getId(), b == null ? null : b.getId(), "PAID", "ACTIVE", null, "staff");
        return u;
    }

    WorkTask task(String kind, String title, Batch b, Duration dueIn, boolean acceptLate, boolean publish) {
        WorkTask t = work.save(null, new WorkService.Input(course.getId(), b == null ? null : b.getId(), kind, title, "Write a program that prints the first ten even numbers.",
                null, clock.instant().plus(dueIn), 10.0, true, true, true, acceptLate), "staff");
        return publish ? work.publish(t.getId()) : t;
    }

    static MockMultipartFile file(String name, int bytes) {
        return new MockMultipartFile("file", name, "application/octet-stream", new byte[bytes]);
    }

    Authentication staff(Role role) {
        User u = User.builder().id(UUID.randomUUID().toString()).email(UUID.randomUUID() + "@staff.test").displayName("Staff").active(true).build();
        u.setRole(role);
        users.save(u);
        var principal = new org.springframework.security.core.userdetails.User(u.getEmail(), "x", List.of());
        Authentication auth = new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority("PERM_ASSESSMENT_VIEW"),
                new SimpleGrantedAuthority("PERM_ASSESSMENT_GRADE"), new SimpleGrantedAuthority("PERM_ASSESSMENT_MANAGE")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        return auth;
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> items(User u) { return (List<Map<String, Object>>) work.mine(u).get("items"); }

    @Test
    @DisplayName("a daily test is set, handed in as text, a link and a file, checked, and the student sees the marks")
    void fullPath() throws Exception {
        User asha = student("Asha", course, morning), bala = student("Bala", course, morning);
        WorkTask draft = task("DAILY", "Day 12: even numbers", null, Duration.ofHours(8), true, false);
        assertTrue(items(asha).isEmpty(), "a draft is not shown to students");
        assertEquals("NOT_FOUND", assertThrows(PortalProblem.class, () -> work.one(asha, draft.getId())).code());

        work.publish(draft.getId());
        work.publish(draft.getId());
        assertEquals(1, notices.findTop20ByUserIdOrderByCreatedAtDesc(asha.getId()).stream().filter(n -> "WORK_NEW".equals(n.getKind())).count(), "told once");
        assertEquals("TODO", items(asha).get(0).get("state"));
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) work.mine(asha).get("daily");
        assertEquals(1L, counts.get("todo"));

        assertEquals("EMPTY", assertThrows(PortalProblem.class, () -> work.submit(asha, draft.getId(), "  ", null, null, false)).code());
        Map<String, Object> handed = work.submit(asha, draft.getId(), "for i in range(2, 21, 2): print(i)", "https://github.com/asha/day12",
                file("../../day 12 answer.py", 300), false);
        assertEquals("SUBMITTED", handed.get("state"));
        WorkSubmission s = submissions.findByWorkIdAndUserId(draft.getId(), asha.getId()).orElseThrow();
        assertEquals("day 12 answer.py", s.getFileName(), "folders in the name are dropped");
        assertTrue(s.getFileStored().matches("[0-9a-f-]{36}\\.py"), "kept under a name made by the server");
        var mine = work.myFile(asha, draft.getId());
        assertEquals(300, Files.size(mine.path()));
        assertThrows(ResponseStatusException.class, () -> work.myFile(bala, draft.getId()), "one student's file is never another's");

        // Handing in again before it is checked replaces it, and the old file is removed from the disk.
        var oldPath = mine.path();
        work.submit(asha, draft.getId(), "second version", null, file("better.zip", 500), false);
        assertFalse(Files.exists(oldPath));
        WorkSubmission again = submissions.findByWorkIdAndUserId(draft.getId(), asha.getId()).orElseThrow();
        assertEquals(2, again.getTimes());
        assertNull(again.getLink());
        // Changing only the text keeps the file when asked to.
        work.submit(asha, draft.getId(), "third version", null, null, true);
        assertEquals("better.zip", submissions.findByWorkIdAndUserId(draft.getId(), asha.getId()).orElseThrow().getFileName());

        // Staff see everyone the work was given to: who is waiting to be checked comes first.
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) work.submissionsOf(draft.getId(), null).get("rows");
        assertEquals(List.of("Asha", "Bala"), rows.stream().map(r -> r.get("name")).toList());
        assertEquals("SUBMITTED", rows.get(0).get("status"));
        assertEquals("NOT_SUBMITTED", rows.get(1).get("status"));

        String sid = again.getId();
        assertThrows(ResponseStatusException.class, () -> work.check(sid, 11.0, null, false, "staff"), "more than the maximum");
        assertThrows(ResponseStatusException.class, () -> work.check(sid, null, null, false, "staff"), "marks are needed");
        assertThrows(ResponseStatusException.class, () -> work.check(sid, null, " ", true, "staff"), "a redo needs a reason");
        work.check(sid, null, "Print them on one line, please.", true, "staff");
        assertEquals("REDO", items(asha).get(0).get("state"));
        work.submit(asha, draft.getId(), "print(*range(2, 21, 2))", null, null, false);
        work.check(sid, 9.0, "Good.", false, "staff");
        Map<String, Object> seen = work.one(asha, draft.getId());
        assertEquals("CHECKED", seen.get("state"));
        assertEquals(9.0, ((Map<?, ?>) seen.get("submission")).get("marks"));
        assertEquals("Good.", ((Map<?, ?>) seen.get("submission")).get("feedback"));
        assertEquals(false, seen.get("canSubmit"));
        assertEquals("CHECKED", assertThrows(PortalProblem.class, () -> work.submit(asha, draft.getId(), "once more", null, null, false)).code());
        List<String> kinds = notices.findTop20ByUserIdOrderByCreatedAtDesc(asha.getId()).stream().map(PortalNotice::getKind).toList();
        assertTrue(kinds.contains("WORK_REDO") && kinds.contains("WORK_CHECKED"));
        assertThrows(ResponseStatusException.class, () -> work.delete(draft.getId()), "work that has been handed in is not deleted");
    }

    @Test
    @DisplayName("only safe kinds of file, within the size limit; only real links")
    void whatIsRefused() {
        User asha = student("Asha", course, morning);
        WorkTask t = task("ASSIGNMENT", "Mini project", null, Duration.ofDays(7), true, true);
        for (String bad : List.of("virus.exe", "page.html", "script.sh", "photo.svg", "noextension")) {
            assertThrows(ResponseStatusException.class, () -> work.submit(asha, t.getId(), null, null, file(bad, 10), false), bad);
        }
        assertThrows(ResponseStatusException.class, () -> work.submit(asha, t.getId(), null, null, file("big.pdf", 10 * 1024 * 1024 + 1), false));
        for (String bad : List.of("javascript:alert(1)", "github.com/asha", "ftp://x.y/z", "file:///etc/passwd")) {
            assertThrows(ResponseStatusException.class, () -> work.submit(asha, t.getId(), null, bad, null, false), bad);
        }
        assertEquals("SUBMITTED", work.submit(asha, t.getId(), null, "https://drive.google.com/file/d/abc", null, false).get("state"));

        // A task that takes links only ignores typed text and refuses a file.
        WorkTask linksOnly = work.publish(work.save(null, new WorkService.Input(course.getId(), null, "ASSIGNMENT", "Deploy it", "Put your site online and paste its address.",
                null, clock.instant().plus(Duration.ofDays(2)), 0.0, false, true, false, true), "staff").getId());
        assertEquals("EMPTY", assertThrows(PortalProblem.class, () -> work.submit(asha, linksOnly.getId(), "here it is", null, null, false)).code());
        assertEquals("NO_FILES", assertThrows(PortalProblem.class, () -> work.submit(asha, linksOnly.getId(), null, null, file("a.pdf", 5), false)).code());
        work.submit(asha, linksOnly.getId(), null, "https://asha.example.com", null, false);
        WorkSubmission s = submissions.findByWorkIdAndUserId(linksOnly.getId(), asha.getId()).orElseThrow();
        assertEquals("CHECKED", work.check(s.getId(), null, null, false, "staff").getStatus(), "work marked out of 0 is only checked");
        assertNull(submissions.findById(s.getId()).orElseThrow().getMarks());

        assertThrows(ResponseStatusException.class, () -> work.save(null, new WorkService.Input(course.getId(), null, "DAILY", "x", "y", null,
                clock.instant(), 10.0, false, false, false, true), "staff"), "no way to hand it in");
        assertThrows(ResponseStatusException.class, () -> work.save(null, new WorkService.Input(course.getId(), null, "QUIZ", "x", "y", null,
                clock.instant(), 10.0, true, true, true, true), "staff"));
    }

    @Test
    @DisplayName("due times: late work is marked late when it is taken, refused when it is not; closed work takes nothing")
    void dueTimes() {
        User asha = student("Asha", course, morning);
        WorkTask lenient = task("DAILY", "Lenient", null, Duration.ofHours(2), true, true);
        WorkTask strict = task("DAILY", "Strict", null, Duration.ofHours(2), false, true);
        clock.advance(Duration.ofHours(3));
        Map<String, Map<String, Object>> byTitle = new java.util.HashMap<>();
        items(asha).forEach(i -> byTitle.put((String) i.get("title"), i));
        assertEquals("OVERDUE", byTitle.get("Lenient").get("state"));
        assertEquals("MISSED", byTitle.get("Strict").get("state"));
        assertEquals(true, work.submit(asha, lenient.getId(), "sorry, late", null, null, false).get("late"));
        assertEquals("LATE", assertThrows(PortalProblem.class, () -> work.submit(asha, strict.getId(), "late", null, null, false)).code());

        WorkTask closed = task("ASSIGNMENT", "Closed", null, Duration.ofDays(3), true, true);
        work.close(closed.getId());
        assertEquals("CLOSED", assertThrows(PortalProblem.class, () -> work.submit(asha, closed.getId(), "x", null, null, false)).code());
        assertEquals("MISSED", work.one(asha, closed.getId()).get("state"));
    }

    @Test
    @DisplayName("work for one batch or course is not seen by another; staff reach only courses they teach")
    void whoSeesWhat() {
        User asha = student("Asha", course, morning), esha = student("Esha", course, evening);
        Course other = newCourse("Tally");
        User tara = student("Tara", other, null);
        WorkTask forMorning = task("DAILY", "Morning only", morning, Duration.ofHours(5), true, true);
        assertEquals(1, items(asha).size());
        assertTrue(items(esha).isEmpty());
        assertTrue(items(tara).isEmpty());
        assertEquals("NOT_FOUND", assertThrows(PortalProblem.class, () -> work.submit(esha, forMorning.getId(), "x", null, null, false)).code());
        assertEquals("NOT_FOUND", assertThrows(PortalProblem.class, () -> work.one(tara, forMorning.getId())).code());
        assertEquals(1, ((List<?>) work.submissionsOf(forMorning.getId(), null).get("rows")).size(), "only the morning batch is listed");

        Authentication outsider = staff(Role.INSTRUCTOR);
        assertThrows(ResponseStatusException.class, () -> staffApi.list(course.getId(), outsider));
        assertThrows(ResponseStatusException.class, () -> staffApi.submissions(forMorning.getId(), outsider));
        assertThrows(ResponseStatusException.class, () -> staffApi.publish(forMorning.getId(), outsider, new MockHttpServletRequest()));
        Authentication admin = staff(Role.ADMIN);
        Map<String, Object> listed = staffApi.list(course.getId(), admin).get(0);
        assertEquals("Morning only", listed.get("title"));
        assertEquals(1, listed.get("students"));
        assertEquals("Morning", listed.get("batch"));
    }

    @Test
    @DisplayName("a student's name, mobile and email can be corrected; they keep their login and their work")
    void editStudent() {
        User asha = student("Asha", course, morning), bala = student("Bala", course, morning);
        Authentication admin = staff(Role.ADMIN);
        var req = new MockHttpServletRequest();
        String newMobile = String.valueOf(phone++);
        staffApi.editStudent(asha.getId(), new StaffWorkController.StudentDetails("Asha  Patil", newMobile, "Asha.P@Example.com"), admin, req);
        User saved = users.findById(asha.getId()).orElseThrow();
        assertEquals("Asha Patil", saved.getDisplayName());
        assertEquals("asha.p@example.com", saved.getEmail());
        assertEquals("asha.p@example.com", accounts.resolveLogin(newMobile).orElseThrow(), "signs in with the new number");
        assertEquals(Role.STUDENT, saved.role());

        java.util.function.Function<StaffWorkController.StudentDetails, String> refused = d ->
                assertThrows(ResponseStatusException.class, () -> staffApi.editStudent(bala.getId(), d, admin, req)).getReason();
        assertTrue(refused.apply(new StaffWorkController.StudentDetails("Bala", newMobile, null)).contains("Another student"));
        assertTrue(refused.apply(new StaffWorkController.StudentDetails("Bala", null, "asha.p@example.com")).contains("another account"));
        assertTrue(refused.apply(new StaffWorkController.StudentDetails("Bala", null, null)).contains("Keep a mobile number or an email"));
        assertTrue(refused.apply(new StaffWorkController.StudentDetails("", "9" + newMobile.substring(1), null)).contains("name"));
        // Email only is fine: the mobile is removed and the student signs in with the email.
        staffApi.editStudent(bala.getId(), new StaffWorkController.StudentDetails("Bala", null, "bala@example.com"), admin, req);
        assertNull(users.findById(bala.getId()).orElseThrow().getPhone());

        Authentication outsider = staff(Role.INSTRUCTOR);
        assertThrows(ResponseStatusException.class, () -> staffApi.editStudent(asha.getId(), new StaffWorkController.StudentDetails("Hacked", null, "h@example.com"), outsider, req));
    }
}
