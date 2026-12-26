package com.devanshedutech.portal;

import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.CameraPhotoRepository;
import com.devanshedutech.portal.repo.IntegrityEventRepository;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.CameraWatch;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.QuickTest;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentViews;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** An exam watched by the student's own camera: what is kept, what counts, and who may see it. */
@SpringBootTest(properties = {"app.portal.enabled=true", "app.crm.media-dir=${java.io.tmpdir}/devansh-camera-test"})
class CameraWatchTest {

    static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2027-03-10T04:30:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    @Autowired PortalAccess access;
    @Autowired QuickTest quick;
    @Autowired CameraWatch camera;
    @Autowired AttemptService attemptService;
    @Autowired StudentAccounts accounts;
    @Autowired StudentViews views;
    @Autowired CourseRepository courses;
    @Autowired LeadRepository leads;
    @Autowired AttemptRepository attempts;
    @Autowired CameraPhotoRepository photos;
    @Autowired IntegrityEventRepository events;

    final MovableClock clock = new MovableClock();
    final String staffId = "staff-" + UUID.randomUUID();
    Course course;
    static long phone = 7400000000L + (System.nanoTime() % 90000000L);

    @BeforeEach
    void setUp() {
        access.setClock(clock);
        String id = UUID.randomUUID().toString();
        course = courses.save(Course.builder().id(id).name("Camera " + id.substring(0, 6)).slug("cam-" + id).build());
    }

    @AfterEach
    void tearDown() {
        access.setClock(Clock.systemUTC());
    }

    User student(String name) {
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name)
                .mobileNumber(String.valueOf(phone++)).stage(Stage.ENROLLED).courseId(course.getId()).build());
        User u = accounts.createFromLead(lead.getId(), null, staffId).user();
        accounts.enrol(u.getId(), course.getId(), null, "PAID", "ACTIVE", null, staffId);
        return u;
    }

    /** The smallest thing that passes for a JPEG: the right first and last bytes, and some length. */
    static MockMultipartFile jpeg() {
        byte[] b = new byte[400];
        b[0] = (byte) 0xFF; b[1] = (byte) 0xD8; b[2] = (byte) 0xFF; b[3] = (byte) 0xE0;
        b[398] = (byte) 0xFF; b[399] = (byte) 0xD9;
        return new MockMultipartFile("photo", "frame.jpg", "image/jpeg", b);
    }

    String exam(String title, boolean watched) {
        QuickTest.Item q = new QuickTest.Item(null, new QuickTest.NewQuestion("SINGLE_CHOICE", null,
                new Paper.Body("Ready?", List.of(new Paper.Option("a", "yes"), new Paper.Option("b", "no")), null, null, null, null),
                new Paper.Key(List.of("a"), null, null, null, null, null, null, null, null, null, null)), 1.0);
        return quick.make(new QuickTest.Input(course.getId(), null, null, title, "EXAM", 30, null, clock.instant().plus(Duration.ofDays(1)), true,
                List.of(q), null, null, false, false, null, null, null, false, null, watched), staffId).testId();
    }

    @Test
    @DisplayName("a phone, a second person and an empty seat are warned and counted; looking away and routine photos are only kept")
    void whatCounts() {
        String testId = exam("Watched exam", true);
        User asha = student("Asha");
        assertEquals(true, views.testDetails(asha, testId).get("camera"), "the student is told before starting");
        Attempt a = attemptService.start(asha, testId, false).attempt();
        String lease = a.getLeaseId();

        var start = camera.photo(asha, a.getId(), lease, "START", jpeg());
        assertEquals("NONE", start.action());
        assertEquals(0, start.strikes());

        clock.advance(Duration.ofSeconds(60));
        var phone = camera.photo(asha, a.getId(), lease, "PHONE", jpeg());
        assertEquals("WARN", phone.action());
        assertEquals(1, phone.strikes());
        assertTrue(phone.message().startsWith("The camera saw a phone. That is 1 of 5."), phone.message());

        // Everyone looks down at the keyboard: noted with its photo, never counted.
        clock.advance(Duration.ofSeconds(60));
        assertEquals("NONE", camera.photo(asha, a.getId(), lease, "LOOKING_AWAY", jpeg()).action());
        clock.advance(Duration.ofSeconds(60));
        assertEquals("NONE", camera.photo(asha, a.getId(), lease, "ROUTINE", jpeg()).action());
        assertEquals(1, attempts.findById(a.getId()).orElseThrow().getStrikes());

        // The camera and a change of window in the same few seconds are one incident.
        clock.advance(Duration.ofSeconds(60));
        assertEquals(2, camera.photo(asha, a.getId(), lease, "PEOPLE", jpeg()).strikes());
        clock.advance(Duration.ofSeconds(3));
        assertEquals("NONE", attemptService.event(asha, a.getId(), lease, "WINDOW_LEFT", 4000L, null).action());
        assertEquals(2, attempts.findById(a.getId()).orElseThrow().getStrikes());

        assertEquals(5, photos.findByAttemptIdOrderByTakenAtAsc(a.getId()).size());
        assertEquals(2, photos.findByAttemptIdOrderByTakenAtAsc(a.getId()).stream().filter(p -> p.getCounted()).count());
        assertTrue(Files.isRegularFile(camera.fileOf(photos.findByAttemptIdOrderByTakenAtAsc(a.getId()).get(0))));

        // The fifth counted moment ends the exam, as the rules said.
        clock.advance(Duration.ofSeconds(60));
        assertEquals(3, camera.photo(asha, a.getId(), lease, "NO_FACE", jpeg()).strikes());
        clock.advance(Duration.ofSeconds(60));
        var last = camera.photo(asha, a.getId(), lease, "PHONE", jpeg());
        assertEquals(4, last.strikes());
        assertTrue(last.message().contains("last warning"), last.message());
        clock.advance(Duration.ofSeconds(60));
        var ended = camera.photo(asha, a.getId(), lease, "PHONE", jpeg());
        assertEquals("SUBMITTED", ended.action());
        assertTrue(ended.message().startsWith("The camera saw a phone. That is 5 of 5 warnings, so the test has been submitted"), ended.message());
        Attempt done = attempts.findById(a.getId()).orElseThrow();
        assertFalse(done.isInProgress());
        assertEquals("POLICY", done.getFinalizedBy());
    }

    @Test
    @DisplayName("only a picture, only during a watched exam, only from the browser that holds it; old photos are deleted")
    void whatIsRefused() {
        String watched = exam("Watched", true), plain = exam("Not watched", false);
        User asha = student("Asha"), bala = student("Bala");
        Attempt a = attemptService.start(asha, watched, false).attempt();

        assertEquals(400, assertThrows(ResponseStatusException.class, () -> camera.photo(asha, a.getId(), a.getLeaseId(), "PHONE",
                new MockMultipartFile("photo", "x.jpg", "image/jpeg", "<script>alert(1)</script>".repeat(20).getBytes()))).getStatusCode().value(), "not a JPEG");
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> camera.photo(asha, a.getId(), a.getLeaseId(), "SELFIE", jpeg())).getStatusCode().value());
        assertThrows(RuntimeException.class, () -> camera.photo(bala, a.getId(), a.getLeaseId(), "PHONE", jpeg()), "someone else's attempt");
        assertThrows(RuntimeException.class, () -> camera.photo(asha, a.getId(), "another-browser", "PHONE", jpeg()), "not the browser that holds the exam");
        assertEquals(0, photos.countByAttemptId(a.getId()));

        Attempt b = attemptService.start(bala, plain, false).attempt();
        assertEquals(false, views.testDetails(bala, plain).get("camera"));
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> camera.photo(bala, b.getId(), b.getLeaseId(), "PHONE", jpeg())).getStatusCode().value());
        // A camera event sent by hand to a test that is not watched changes nothing.
        assertEquals("NONE", attemptService.event(bala, b.getId(), b.getLeaseId(), "CAMERA_PHONE", null, null).action());
        assertEquals(0, attempts.findById(b.getId()).orElseThrow().getStrikes());

        camera.photo(asha, a.getId(), a.getLeaseId(), "PHONE", jpeg());
        var file = camera.fileOf(photos.findByAttemptIdOrderByTakenAtAsc(a.getId()).get(0));
        assertEquals(0, camera.purge(clock.instant().minus(Duration.ofDays(30))), "a fresh photo stays");
        assertTrue(camera.purge(clock.instant().plus(Duration.ofDays(31))) >= 1);
        assertFalse(Files.exists(file), "the picture itself is gone, not only its record");
        assertEquals(0, photos.countByAttemptId(a.getId()));
    }
}
