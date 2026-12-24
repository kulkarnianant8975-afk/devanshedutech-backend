package com.devanshedutech.portal;

import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.PracticeProgress;
import com.devanshedutech.portal.repo.PracticeProgressRepository;
import com.devanshedutech.portal.service.Json;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.PracticeCatalog;
import com.devanshedutech.portal.service.PracticeService;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The practice area's rules, without a runner: the content is sound, stages open in order, nothing secret is shown. */
@SpringBootTest(properties = "app.portal.enabled=true")
class PracticeTest {

    @Autowired PracticeCatalog catalog;
    @Autowired PracticeService practice;
    @Autowired PracticeProgressRepository progress;
    @Autowired StudentAccounts accounts;
    @Autowired LeadRepository leads;
    @Autowired CourseRepository courses;

    static long phone = 7300000000L + (System.nanoTime() % 90000000L);

    User student(String name, String courseName) {
        String id = UUID.randomUUID().toString();
        Course c = courses.save(Course.builder().id(id).name(courseName).slug("p-" + id).build());
        Lead lead = leads.save(Lead.builder().id(UUID.randomUUID().toString()).fullName(name).mobileNumber(String.valueOf(phone++)).stage(Stage.ENROLLED).courseId(c.getId()).build());
        User u = accounts.createFromLead(lead.getId(), null, "staff").user();
        accounts.enrol(u.getId(), c.getId(), null, "PAID", "ACTIVE", null, "staff");
        return u;
    }

    void solve(User u, String track, String key, int points) {
        progress.save(PracticeProgress.builder().id(UUID.randomUUID().toString()).userId(u.getId()).trackId(track).problemKey(key).status("SOLVED")
                .bestFraction(1.0).points(points).attempts(1).firstAt(Instant.now()).solvedAt(Instant.now()).updatedAt(Instant.now()).build());
    }

    @Test
    @DisplayName("the catalogue is complete: every coding problem has examples, hidden tests with expected output and a reference")
    void catalogueIsSound() {
        PracticeCatalog.Track python = catalog.track("python");
        assertNotNull(python);
        assertEquals(List.of("python", "java", "c", "cpp", "javascript"), catalog.tracks().stream().filter(t -> !t.sql()).map(PracticeCatalog.Track::id).toList());
        List<PracticeCatalog.Problem> problems = catalog.problems(python);
        assertEquals(32, problems.size());
        assertEquals(4, catalog.stages(python).size());
        Set<String> keys = new HashSet<>();
        for (PracticeCatalog.Problem p : problems) {
            assertTrue(keys.add(p.key()), "duplicate " + p.key());
            assertTrue(p.stage() >= 1 && p.stage() <= 4);
            assertTrue(List.of("Easy", "Medium", "Hard").contains(p.difficulty()));
            assertTrue(p.points() == 10 || p.points() == 20 || p.points() == 30);
            assertFalse(p.samples().isEmpty(), p.key() + " has no example");
            assertTrue(p.tests().stream().anyMatch(t -> !Boolean.TRUE.equals(t.visible())), p.key() + " has no hidden test");
            assertTrue(p.tests().stream().allMatch(t -> t.expected() != null && !t.expected().isBlank()), p.key() + " has a test without an answer");
            assertTrue(p.reference() != null && p.reference().contains("print"), p.key() + " has no reference");
            assertTrue(p.prompt().contains("Input") && p.prompt().contains("Output"));
        }
        for (int stage = 1; stage <= 4; stage++) {
            int s = stage;
            assertEquals(8, problems.stream().filter(p -> p.stage() == s).count());
        }
        // Each language gets its own starting code and only its own language.
        for (PracticeCatalog.Track t : catalog.tracks()) {
            if (t.sql()) continue;
            var body = catalog.body(t, problems.get(0));
            assertEquals(List.of(t.language()), body.code().languages());
            assertFalse(body.code().starter().get(t.language()).isBlank());
        }
        if (catalog.track("sql") != null) {
            assertEquals(32, catalog.problems(catalog.track("sql")).size());
            assertEquals(5, catalog.stages(catalog.track("sql")).size());
        }
    }

    @Test
    @DisplayName("tracks that suit the student's course come first")
    void recommendedTracks() {
        assertEquals(List.of("c", "cpp"), catalog.recommendedFor("Foundation using C, C++"));
        assertTrue(catalog.recommendedFor("Full Stack Java Development").indexOf("java") == 0);
        assertTrue(catalog.recommendedFor("Full Stack Python Development").indexOf("python") == 0);
        assertTrue(catalog.recommendedFor("AI & Machine Learning").contains("python"));
        assertTrue(catalog.recommendedFor("Tally").isEmpty());
        assertTrue(catalog.recommendedFor("Communication Skills").isEmpty());

        User asha = student("Asha", "Full Stack Java Development");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tracks = (List<Map<String, Object>>) practice.home(asha).get("tracks");
        assertEquals("java", tracks.get(0).get("id"));
        assertEquals(true, tracks.get(0).get("recommended"));
        assertTrue(tracks.stream().anyMatch(t -> "c".equals(t.get("id")) && Boolean.FALSE.equals(t.get("recommended"))), "every track is still open to her");
    }

    @Test
    @DisplayName("stages open one after another: six of eight in a stage opens the next")
    void stagesUnlockInOrder() {
        User asha = student("Asha", "Full Stack Python Development");
        PracticeCatalog.Track python = catalog.track("python");
        List<PracticeCatalog.Problem> stage1 = catalog.problems(python).stream().filter(p -> p.stage() == 1).toList();
        PracticeCatalog.Problem firstOfTwo = catalog.problems(python).stream().filter(p -> p.stage() == 2).findFirst().orElseThrow();

        Map<String, Object> view = practice.track(asha, "python");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = (List<Map<String, Object>>) view.get("stages");
        assertEquals(true, stages.get(0).get("unlocked"));
        assertEquals(false, stages.get(1).get("unlocked"));
        assertEquals(6L, stages.get(1).get("toUnlock"));
        assertNotNull(practice.problem(asha, "python", stage1.get(0).key()).get("question"));
        assertEquals("LOCKED", assertThrows(PortalProblem.class, () -> practice.problem(asha, "python", firstOfTwo.key())).code());
        assertEquals("LOCKED", assertThrows(PortalProblem.class, () -> practice.hint(asha, "python", firstOfTwo.key())).code());

        for (int i = 0; i < 5; i++) solve(asha, "python", stage1.get(i).key(), 10);
        assertEquals("LOCKED", assertThrows(PortalProblem.class, () -> practice.problem(asha, "python", firstOfTwo.key())).code(), "five is not enough");
        solve(asha, "python", stage1.get(5).key(), 10);
        Map<String, Object> opened = practice.problem(asha, "python", firstOfTwo.key());
        assertEquals(2, opened.get("stage"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> after = (List<Map<String, Object>>) practice.track(asha, "python").get("stages");
        assertEquals(true, after.get(1).get("unlocked"));
        assertEquals(false, after.get(2).get("unlocked"), "stage three waits for stage two");

        // Progress in one language does not open another: each track is its own ladder.
        assertEquals("LOCKED", assertThrows(PortalProblem.class, () -> practice.problem(asha, "java", firstOfTwo.key())).code());
        assertEquals(60, practice.home(asha).get("points"));
        assertEquals("NOT_FOUND", assertThrows(PortalProblem.class, () -> practice.track(asha, "cobol")).code());
    }

    @Test
    @DisplayName("a problem page carries no hidden test, expected output or reference; the explanation waits until it is solved")
    void nothingSecretIsShown() {
        User asha = student("Asha", "Full Stack Python Development");
        PracticeCatalog.Track python = catalog.track("python");
        PracticeCatalog.Problem p = catalog.problem(python, "leap-year");
        String page = Json.write(practice.problem(asha, "python", "leap-year"));
        assertFalse(page.contains("\"expected\""), "expected outputs of tests leaked");
        assertFalse(page.contains("\"tests\""), "tests leaked");
        assertFalse(page.contains(p.reference().trim().split("\n")[1]), "the reference solution leaked");
        assertFalse(page.contains("2100"), "a hidden input leaked");
        assertTrue(page.contains("2024"), "the examples are shown");
        assertEquals(true, practice.problem(asha, "python", "leap-year").get("hasHint"));
        assertNotNull(practice.hint(asha, "python", "leap-year").get("hint"));
        String track = Json.write(practice.track(asha, "python"));
        assertFalse(track.contains("\"reference\"") || track.contains("\"expected\""));
    }

    @Test
    @DisplayName("the practice leaderboard ranks by points under nicknames; equal points share a rank")
    void leaderboard() {
        User a = student("Asha", "Full Stack Python Development"), b = student("Bala", "Full Stack Python Development"), c = student("Chitra", "Tally");
        solve(a, "python", "add-two", 100_000);
        solve(b, "python", "add-two", 100_000);
        solve(c, "c", "add-two", 99_990);
        @SuppressWarnings("unchecked")
        Map<String, Object> board = (Map<String, Object>) practice.home(c).get("leaderboard");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> top = (List<Map<String, Object>>) board.get("top");
        assertEquals(1, top.get(0).get("rank"));
        assertEquals(1, top.get(1).get("rank"), "equal points, equal rank");
        assertEquals(3, top.get(2).get("rank"));
        assertEquals("You", top.get(2).get("name"));
        assertTrue(String.valueOf(top.get(0).get("name")).startsWith("Learner-"), "other students appear under a nickname, never their real name");
        assertFalse(Json.write(board).contains("Asha"));
        @SuppressWarnings("unchecked")
        Map<String, Object> me = (Map<String, Object>) board.get("me");
        assertEquals(3, me.get("rank"));

        List<Map<String, Object>> staff = practice.forStudents(List.of(a.getId(), c.getId()));
        assertEquals("Asha", staff.get(0).get("name"));
        assertEquals(Map.of("Python", 1L), staff.get(0).get("tracks"));
    }
}
