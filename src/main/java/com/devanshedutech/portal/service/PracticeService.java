package com.devanshedutech.portal.service;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.PracticeProgress;
import com.devanshedutech.portal.model.PracticeSubmission;
import com.devanshedutech.portal.model.StudentProfile;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.PracticeProgressRepository;
import com.devanshedutech.portal.repo.PracticeSubmissionRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The practice area: problems a student solves in their own time, in stages that open one
 * after another, for points. It is separate from tests: nothing here is timed, watched or
 * counted towards a rank in a course, and a student may submit as often as they like.
 *
 * <p>Any student with a portal login may practise any track. Their code runs in the same
 * isolated runner as lab questions do; expected outputs, hidden tests and reference answers
 * stay on the server.</p>
 */
@Service
public class PracticeService {

    /** The share of a stage that must be solved before the next one opens. */
    static final double UNLOCK_SHARE = 0.7;
    static final int MAX_SOURCE = 60_000;

    private final PracticeCatalog catalog;
    private final PracticeProgressRepository progress;
    private final PracticeSubmissionRepository submissions;
    private final LabGrading grading;
    private final LabService labs;
    private final Runner runner;
    private final PortalAccess access;
    private final EnrolmentRepository enrolments;
    private final CourseRepository courses;
    private final StudentProfileRepository profiles;
    private final UserRepository users;

    public PracticeService(PracticeCatalog catalog, PracticeProgressRepository progress, PracticeSubmissionRepository submissions,
                           LabGrading grading, LabService labs, Runner runner, PortalAccess access, EnrolmentRepository enrolments,
                           CourseRepository courses, StudentProfileRepository profiles, UserRepository users) {
        this.catalog = catalog;
        this.progress = progress;
        this.submissions = submissions;
        this.grading = grading;
        this.labs = labs;
        this.runner = runner;
        this.access = access;
        this.enrolments = enrolments;
        this.courses = courses;
        this.profiles = profiles;
        this.users = users;
    }

    private static Map<String, Object> obj(Object... pairs) {
        return StudentViews.obj(pairs);
    }

    private Instant now() { return access.clock().instant(); }

    private PracticeCatalog.Track requireTrack(String id) {
        PracticeCatalog.Track t = catalog.track(id);
        if (t == null) throw new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That practice track does not exist.");
        return t;
    }

    /** Problems needed in a stage before the next one opens. */
    static int needed(int inStage) {
        return (int) Math.ceil(inStage * UNLOCK_SHARE);
    }

    /** The highest stage number open to this student in a track. Stage 1 is always open. */
    int openUpTo(PracticeCatalog.Track t, Map<String, PracticeProgress> mine) {
        int open = 1;
        for (PracticeCatalog.Stage s : catalog.stages(t)) {
            if (s.number() > open) break;
            List<PracticeCatalog.Problem> here = catalog.problems(t).stream().filter(p -> p.stage() == s.number()).toList();
            long solved = here.stream().filter(p -> solved(mine.get(p.key()))).count();
            if (solved >= needed(here.size())) open = s.number() + 1;
        }
        return Math.min(open, catalog.stages(t).size());
    }

    private static boolean solved(PracticeProgress p) { return p != null && "SOLVED".equals(p.getStatus()); }

    private Map<String, PracticeProgress> mine(User student, PracticeCatalog.Track t) {
        return progress.findByUserIdAndTrackId(student.getId(), t.id()).stream()
                .collect(Collectors.toMap(PracticeProgress::getProblemKey, p -> p, (a, b) -> a));
    }

    // ------------------------------------------------------------------ what a student sees

    /** Every track with this student's progress, the tracks that suit their course first, and the leaderboard. */
    public Map<String, Object> home(User student) {
        Map<String, List<PracticeProgress>> byTrack = progress.findByUserId(student.getId()).stream().collect(Collectors.groupingBy(PracticeProgress::getTrackId));
        Set<String> recommended = new LinkedHashSet<>();
        for (Enrolment e : enrolments.findByUserId(student.getId())) {
            if ("REVOKED".equals(e.getStatus())) continue;
            courses.findById(e.getCourseId()).ifPresent(c -> recommended.addAll(catalog.recommendedFor(c.getName())));
        }
        List<Map<String, Object>> tracks = new ArrayList<>();
        int points = 0, solvedAll = 0;
        for (PracticeCatalog.Track t : catalog.tracks()) {
            Map<String, PracticeProgress> mine = byTrack.getOrDefault(t.id(), List.of()).stream().collect(Collectors.toMap(PracticeProgress::getProblemKey, p -> p, (a, b) -> a));
            List<PracticeCatalog.Problem> problems = catalog.problems(t);
            int earned = mine.values().stream().mapToInt(p -> p.getPoints() == null ? 0 : p.getPoints()).sum();
            int solved = (int) problems.stream().filter(p -> solved(mine.get(p.key()))).count();
            points += earned;
            solvedAll += solved;
            int open = openUpTo(t, mine);
            PracticeCatalog.Problem next = problems.stream().filter(p -> p.stage() <= open && !solved(mine.get(p.key()))).findFirst().orElse(null);
            tracks.add(obj("id", t.id(), "title", t.title(), "kind", t.kind(), "about", t.about(),
                    "problems", problems.size(), "solved", solved, "points", earned,
                    "maxPoints", problems.stream().mapToInt(PracticeCatalog.Problem::points).sum(),
                    "stages", catalog.stages(t).size(), "stage", open, "stageTitle", catalog.stageTitle(t, open),
                    "recommended", recommended.contains(t.id()), "started", !mine.isEmpty(),
                    "next", next == null ? null : obj("key", next.key(), "title", next.title())));
        }
        // Recommended tracks first, in the order the course suggests; then the rest as listed.
        List<String> order = new ArrayList<>(recommended);
        tracks.sort(Comparator.comparingInt(m -> { int i = order.indexOf((String) m.get("id")); return i < 0 ? 99 : i; }));
        return obj("points", points, "solved", solvedAll, "tracks", tracks, "leaderboard", leaderboard(student.getId()),
                "available", runner.health().configured());
    }

    /** The ten students with the most practice points, under their nicknames, and where this student stands. */
    public Map<String, Object> leaderboard(String viewerId) {
        List<Object[]> totals = progress.totals();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object[] r : totals) {
            long pts = r[1] == null ? 0 : ((Number) r[1]).longValue();
            if (pts <= 0) continue;
            rows.add(obj("userId", r[0], "points", pts, "solved", r[2] == null ? 0 : ((Number) r[2]).longValue()));
        }
        rows.sort(Comparator.comparingLong((Map<String, Object> m) -> (long) m.get("points")).reversed());
        Map<String, String> alias = profiles.findAllById(rows.stream().map(m -> (String) m.get("userId")).toList()).stream()
                .collect(Collectors.toMap(StudentProfile::getUserId, p -> p.getAlias() == null ? "Learner" : p.getAlias()));
        List<Map<String, Object>> top = new ArrayList<>();
        Map<String, Object> me = null;
        int rank = 0;
        long previous = -1;
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> r = rows.get(i);
            long pts = (long) r.get("points");
            if (pts != previous) rank = i + 1;   // equal points share a rank
            previous = pts;
            boolean mineRow = r.get("userId").equals(viewerId);
            Map<String, Object> row = obj("rank", rank, "name", mineRow ? "You" : alias.getOrDefault((String) r.get("userId"), "Learner"),
                    "me", mineRow, "points", pts, "solved", r.get("solved"));
            if (i < 10) top.add(row);
            if (mineRow) me = row;
        }
        return obj("top", top, "me", me, "students", rows.size());
    }

    /** One track: its stages, which are open, and every problem with this student's status. */
    public Map<String, Object> track(User student, String trackId) {
        PracticeCatalog.Track t = requireTrack(trackId);
        Map<String, PracticeProgress> mine = mine(student, t);
        int open = openUpTo(t, mine);
        List<Map<String, Object>> stages = new ArrayList<>();
        for (PracticeCatalog.Stage s : catalog.stages(t)) {
            List<PracticeCatalog.Problem> here = catalog.problems(t).stream().filter(p -> p.stage() == s.number()).toList();
            long solved = here.stream().filter(p -> solved(mine.get(p.key()))).count();
            boolean unlocked = s.number() <= open;
            int toOpen = needed(here.size());
            List<PracticeCatalog.Problem> before = catalog.problems(t).stream().filter(p -> p.stage() == s.number() - 1).toList();
            long solvedBefore = before.stream().filter(p -> solved(mine.get(p.key()))).count();
            stages.add(obj("number", s.number(), "title", s.title(), "about", s.about(), "unlocked", unlocked,
                    "solved", solved, "total", here.size(), "neededForNext", toOpen,
                    // For a locked stage: how many more of the stage before it are needed.
                    "toUnlock", unlocked ? 0 : Math.max(0, needed(before.size()) - solvedBefore),
                    "points", here.stream().mapToInt(p -> { PracticeProgress pr = mine.get(p.key()); return pr == null || pr.getPoints() == null ? 0 : pr.getPoints(); }).sum(),
                    "maxPoints", here.stream().mapToInt(PracticeCatalog.Problem::points).sum(),
                    // A locked stage shows what is coming, but not the problems themselves.
                    "problems", here.stream().map(p -> {
                        PracticeProgress pr = mine.get(p.key());
                        return obj("key", p.key(), "title", p.title(), "difficulty", p.difficulty(), "points", p.points(),
                                "status", pr == null ? "NEW" : pr.getStatus(), "earned", pr == null ? 0 : pr.getPoints(),
                                "attempts", pr == null ? 0 : pr.getAttempts());
                    }).toList()));
        }
        return obj("id", t.id(), "title", t.title(), "kind", t.kind(), "about", t.about(), "stage", open, "stages", stages,
                "points", mine.values().stream().mapToInt(p -> p.getPoints() == null ? 0 : p.getPoints()).sum(),
                "maxPoints", catalog.problems(t).stream().mapToInt(PracticeCatalog.Problem::points).sum());
    }

    private PracticeCatalog.Problem requireOpen(User student, PracticeCatalog.Track t, String key, Map<String, PracticeProgress> mine) {
        PracticeCatalog.Problem p = catalog.problem(t, key);
        if (p == null) throw new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That problem does not exist.");
        if (p.stage() > openUpTo(t, mine)) {
            throw new PortalProblem(HttpStatus.FORBIDDEN, "LOCKED",
                    "This stage is still locked. Solve more problems in the stage before it to open it.");
        }
        return p;
    }

    /** One problem, ready to work on: the statement, the student's last code, and where to go next. */
    public Map<String, Object> problem(User student, String trackId, String key) {
        PracticeCatalog.Track t = requireTrack(trackId);
        Map<String, PracticeProgress> mine = mine(student, t);
        PracticeCatalog.Problem p = requireOpen(student, t, key, mine);
        PracticeProgress pr = mine.get(p.key());
        Paper.FrozenQuestion q = catalog.question(t, p);
        List<PracticeCatalog.Problem> all = catalog.problems(t);
        int at = all.indexOf(p);
        int open = openUpTo(t, mine);
        PracticeCatalog.Problem previous = at > 0 ? all.get(at - 1) : null;
        PracticeCatalog.Problem next = at + 1 < all.size() && all.get(at + 1).stage() <= open ? all.get(at + 1) : null;
        boolean done = solved(pr);
        return obj("track", obj("id", t.id(), "title", t.title(), "kind", t.kind()),
                "key", p.key(), "title", p.title(), "difficulty", p.difficulty(), "points", p.points(),
                "stage", p.stage(), "stageTitle", catalog.stageTitle(t, p.stage()),
                "question", obj("id", q.id(), "version", 1, "type", q.type(), "title", q.title(), "topic", q.topic(), "body", q.body(),
                        "marks", q.marks(), "negative", 0),
                "status", pr == null ? "NEW" : pr.getStatus(), "earned", pr == null ? 0 : pr.getPoints(),
                "attempts", pr == null ? 0 : pr.getAttempts(),
                "draft", pr == null || pr.getLastSource() == null ? null : obj("language", pr.getLastLanguage(), "source", pr.getLastSource()),
                "hasHint", p.hint() != null && !p.hint().isBlank(),
                // The explanation is the reward for solving it, not a shortcut to it.
                "explanation", done ? p.explanation() : null,
                "previous", previous == null ? null : obj("key", previous.key(), "title", previous.title()),
                "next", next == null ? null : obj("key", next.key(), "title", next.title()),
                "history", submissions.findTop10ByUserIdAndTrackIdAndProblemKeyOrderByCreatedAtDesc(student.getId(), t.id(), p.key()).stream()
                        .map(s -> obj("at", s.getCreatedAt(), "verdict", s.getVerdict(), "passed", s.getPassed(), "total", s.getTotal(), "language", s.getLanguage())).toList());
    }

    public Map<String, Object> hint(User student, String trackId, String key) {
        PracticeCatalog.Track t = requireTrack(trackId);
        PracticeCatalog.Problem p = requireOpen(student, t, key, mine(student, t));
        return obj("hint", p.hint() == null || p.hint().isBlank() ? null : p.hint());
    }

    // ------------------------------------------------------------------ running and submitting

    private static void checkSource(String source) {
        if (source == null || source.isBlank()) throw new PortalProblem(HttpStatus.BAD_REQUEST, "EMPTY", "Write some code first.");
        if (source.length() > MAX_SOURCE) throw new PortalProblem(HttpStatus.BAD_REQUEST, "TOO_LONG", "That is more code than a practice problem can take.");
    }

    private PracticeProgress touch(User student, PracticeCatalog.Track t, PracticeCatalog.Problem p, String language, String source) {
        Instant now = now();
        PracticeProgress pr = progress.findByUserIdAndTrackIdAndProblemKey(student.getId(), t.id(), p.key()).orElse(null);
        if (pr == null) {
            pr = PracticeProgress.builder().id(UUID.randomUUID().toString()).userId(student.getId()).trackId(t.id()).problemKey(p.key())
                    .status("ATTEMPTED").bestFraction(0.0).points(0).attempts(0).firstAt(now).updatedAt(now).build();
        }
        pr.setLastLanguage(language);
        pr.setLastSource(source);
        pr.setUpdatedAt(now);
        try {
            return progress.saveAndFlush(pr);
        } catch (DataIntegrityViolationException e) {
            // Two tabs started the same problem in the same instant: use the row that won.
            PracticeProgress other = progress.findByUserIdAndTrackIdAndProblemKey(student.getId(), t.id(), p.key()).orElseThrow();
            other.setLastLanguage(language);
            other.setLastSource(source);
            other.setUpdatedAt(now);
            return progress.save(other);
        }
    }

    /** Run with the student's own input, or against the examples. Never touches a hidden test. */
    public Map<String, Object> run(User student, String trackId, String key, String source, String stdin, boolean samples) {
        PracticeCatalog.Track t = requireTrack(trackId);
        if (t.sql()) throw new PortalProblem(HttpStatus.BAD_REQUEST, "WRONG_KIND", "This is an SQL problem.");
        PracticeCatalog.Problem p = requireOpen(student, t, key, mine(student, t));
        checkSource(source);
        touch(student, t, p, t.language(), source);
        Paper.FrozenQuestion q = catalog.question(t, p);
        if (samples) {
            CodeGrader.Report report = labs.withPlace(() -> grading.runTests(q, catalog.key(t, p), t.language(), source, true));
            return obj("mode", "samples", "status", report.status(), "compileError", report.compileError(),
                    "passed", report.passed(), "total", report.total(), "cases", report.cases(), "memoryKb", report.memoryKb());
        }
        Runner.CodeResult result = labs.withPlace(() -> runner.code(t.language(), source,
                List.of(new Runner.CaseInput("custom", stdin == null ? "" : stdin)),
                LabGrading.timeLimit(q.body().code()), LabGrading.memory(q.body().code())));
        Runner.CaseResult c = result.cases() == null || result.cases().isEmpty() ? null : result.cases().get(0);
        return obj("mode", "custom", "status", c == null ? result.status() : c.status(),
                "compileError", result.compile() == null ? null : result.compile().stderr(),
                "stdout", c == null ? null : c.stdout(), "stderr", c == null ? result.message() : c.stderr(),
                "exitCode", c == null ? null : c.exitCode(), "timeMs", c == null ? null : c.timeMs(), "memoryKb", result.memoryKb());
    }

    /** Runs a query in the student's own read-only copy of the practice data. */
    public Map<String, Object> runSql(User student, String trackId, String key, String sql, boolean reset) {
        PracticeCatalog.Track t = requireTrack(trackId);
        if (!t.sql()) throw new PortalProblem(HttpStatus.BAD_REQUEST, "WRONG_KIND", "This is a coding problem.");
        PracticeCatalog.Problem p = requireOpen(student, t, key, mine(student, t));
        String setup = catalog.setup(p);
        String env = LabService.sqlEnv("practice:" + student.getId(), p.key(), "read", setup);
        if (reset && (sql == null || sql.isBlank())) {
            labs.withPlace(() -> { runner.sqlReset(env); return null; });
            return obj("ok", true, "reset", true);
        }
        checkSource(sql);
        touch(student, t, p, "sql", sql);
        Runner.SqlResult r = labs.withPlace(() -> runner.sqlRun(env, setup, sql, "read", 200, reset));
        Map<String, Object> out = obj("ok", r.ok(), "columns", r.columns(), "rows", r.rows(), "rowCount", r.rowCount(),
                "truncated", Boolean.TRUE.equals(r.truncated()), "command", r.command(), "timeMs", r.timeMs(), "mode", "read");
        if (r.error() != null) {
            int[] where = LabService.lineAndColumn(sql, r.error().position());
            out.put("error", obj("message", r.error().message(), "detail", r.error().detail(), "hint", r.error().hint(),
                    "line", where == null ? null : where[0], "column", where == null ? null : where[1]));
        }
        return out;
    }

    /**
     * Judges the code on every test, hidden ones included, and records the result. The best
     * result so far is what counts: a later, worse submission never takes points away.
     */
    public Map<String, Object> submit(User student, String trackId, String key, String source) {
        PracticeCatalog.Track t = requireTrack(trackId);
        Map<String, PracticeProgress> before = mine(student, t);
        PracticeCatalog.Problem p = requireOpen(student, t, key, before);
        checkSource(source);
        int openBefore = openUpTo(t, before);
        Paper.FrozenQuestion q = catalog.question(t, p);
        Paper.Key answer = catalog.key(t, p);

        double fraction;
        int passed, total;
        String verdict;
        Map<String, Object> feedback = new LinkedHashMap<>();
        if (t.sql()) {
            List<LabGrading.FixtureVerdict> verdicts = labs.withPlace(() -> grading.judgeSql(q, answer.sql(), source));
            passed = (int) verdicts.stream().filter(v -> "MATCH".equals(v.outcome())).count();
            total = verdicts.size();
            // Right on the data you can see but wrong on other data is wrong: the query has to be correct, not lucky.
            fraction = passed == total && total > 0 ? 1 : 0;
            verdict = fraction == 1 ? "ACCEPTED" : "WRONG";
            feedback.put("kind", "SQL");
            feedback.put("passed", passed);
            feedback.put("total", total);
            feedback.put("fixtures", verdicts);
        } else {
            CodeGrader.Report report = labs.withPlace(() -> grading.runTests(q, answer, t.language(), source, false));
            passed = report.passed();
            total = report.total();
            fraction = report.fraction();
            verdict = !"OK".equals(report.status()) ? "COMPILE_ERROR" : fraction >= 1 ? "ACCEPTED" : fraction > 0 ? "PARTIAL" : "WRONG";
            feedback.put("kind", "CODE");
            feedback.put("language", t.language());
            feedback.put("status", report.status());
            feedback.put("compileError", report.compileError());
            feedback.put("passed", passed);
            feedback.put("total", total);
            feedback.put("groups", report.groups());
            feedback.put("cases", report.cases());
            feedback.put("memoryKb", report.memoryKb());
        }

        Instant now = now();
        submissions.save(PracticeSubmission.builder().id(UUID.randomUUID().toString()).userId(student.getId()).trackId(t.id())
                .problemKey(p.key()).language(t.sql() ? "sql" : t.language()).source(source).verdict(verdict).passed(passed).total(total).createdAt(now).build());
        PracticeProgress pr = touch(student, t, p, t.sql() ? "sql" : t.language(), source);
        boolean wasSolved = solved(pr);
        int earnedBefore = pr.getPoints() == null ? 0 : pr.getPoints();
        pr.setAttempts((pr.getAttempts() == null ? 0 : pr.getAttempts()) + 1);
        if (fraction > (pr.getBestFraction() == null ? 0 : pr.getBestFraction())) {
            pr.setBestFraction(fraction);
            pr.setPoints((int) Math.round(p.points() * fraction));
        }
        if (fraction >= 1 && !wasSolved) {
            pr.setStatus("SOLVED");
            pr.setSolvedAt(now);
        }
        progress.save(pr);

        Map<String, PracticeProgress> after = mine(student, t);
        int openAfter = openUpTo(t, after);
        List<PracticeCatalog.Problem> all = catalog.problems(t);
        int at = all.indexOf(p);
        PracticeCatalog.Problem next = at + 1 < all.size() && all.get(at + 1).stage() <= openAfter ? all.get(at + 1) : null;
        boolean solvedNow = fraction >= 1;
        return obj("recorded", true, "submittedAt", now, "submissions", pr.getAttempts(), "limit", 0, "graded", true,
                "rule", "Practice: submit as often as you like. Your best result is the one that counts.",
                "feedback", feedback, "verdict", verdict, "passed", passed, "total", total,
                "awarded", (int) Math.round(p.points() * fraction), "marks", p.points(),
                "solved", solvedNow, "firstSolve", solvedNow && !wasSolved, "earned", pr.getPoints(), "gained", pr.getPoints() - earnedBefore,
                "explanation", solvedNow ? p.explanation() : null,
                "unlockedStage", openAfter > openBefore ? obj("number", openAfter, "title", catalog.stageTitle(t, openAfter)) : null,
                "next", next == null ? null : obj("key", next.key(), "title", next.title()));
    }

    // ------------------------------------------------------------------ for staff

    /** Practice done by a set of students: points, problems solved, by track, and when they last practised. */
    public List<Map<String, Object>> forStudents(List<String> userIds) {
        Map<String, List<PracticeProgress>> by = progress.findByUserIdIn(userIds).stream().collect(Collectors.groupingBy(PracticeProgress::getUserId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (String id : userIds) {
            List<PracticeProgress> rows = by.getOrDefault(id, List.of());
            Map<String, Object> perTrack = new LinkedHashMap<>();
            for (PracticeCatalog.Track t : catalog.tracks()) {
                long solved = rows.stream().filter(r -> t.id().equals(r.getTrackId()) && solved(r)).count();
                if (solved > 0) perTrack.put(t.title(), solved);
            }
            out.add(obj("userId", id, "name", users.findById(id).map(User::displayNameOrEmail).orElse("Student"),
                    "points", rows.stream().mapToInt(r -> r.getPoints() == null ? 0 : r.getPoints()).sum(),
                    "solved", rows.stream().filter(PracticeService::solved).count(),
                    "attempted", rows.size(), "tracks", perTrack,
                    "lastActive", rows.stream().map(PracticeProgress::getUpdatedAt).max(Comparator.naturalOrder()).orElse(null)));
        }
        out.sort(Comparator.comparingInt((Map<String, Object> m) -> (int) m.get("points")).reversed());
        return out;
    }
}
