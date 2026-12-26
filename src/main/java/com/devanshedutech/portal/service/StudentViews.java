package com.devanshedutech.portal.service;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Exemption;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.ScoreChange;
import com.devanshedutech.portal.model.StudentProfile;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.ExemptionRepository;
import com.devanshedutech.portal.repo.ScoreChangeRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Everything a student reads: dashboard, course, test details, the paper and results. */
@Service
public class StudentViews {

    private final PortalAccess access;
    private final AttemptService attemptService;
    private final Leaderboards leaderboards;
    private final CourseRepository courses;
    private final BatchRepository batches;
    private final TestSeriesRepository seriesRepo;
    private final AssessmentRepository tests;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final ExemptionRepository exemptions;
    private final ScoreChangeRepository changes;
    private final StudentProfileRepository profiles;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy
    private StudentExtras extras;

    public StudentViews(PortalAccess access, AttemptService attemptService, Leaderboards leaderboards,
                        CourseRepository courses, BatchRepository batches, TestSeriesRepository seriesRepo,
                        AssessmentRepository tests, AttemptRepository attempts, AttemptAnswerRepository answers,
                        ExemptionRepository exemptions, ScoreChangeRepository changes, StudentProfileRepository profiles) {
        this.access = access;
        this.attemptService = attemptService;
        this.leaderboards = leaderboards;
        this.courses = courses;
        this.batches = batches;
        this.seriesRepo = seriesRepo;
        this.tests = tests;
        this.attempts = attempts;
        this.answers = answers;
        this.exemptions = exemptions;
        this.changes = changes;
        this.profiles = profiles;
    }

    /** A map that keeps its order and allows nulls, for JSON that is assembled field by field. */
    static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    private Instant now() { return access.clock().instant(); }

    // ------------------------------------------------------------------ profile

    public Map<String, Object> me(User student) {
        StudentProfile profile = profiles.findById(student.getId()).orElse(null);
        return obj("id", student.getId(),
                "name", student.displayNameOrEmail(),
                "alias", profile == null ? null : profile.getAlias(),
                "mustChangePassword", profile != null && Boolean.TRUE.equals(profile.getMustChangePassword()),
                "serverNow", now());
    }

    // ------------------------------------------------------------------ one test as a student sees it in a list

    private Map<String, Object> testCard(Assessment t, Enrolment e, List<Attempt> mine, boolean exempt) {
        AttemptService.Gate gate = attemptService.gate(t, e, mine, exempt);
        Attempt latest = mine.stream().filter(a -> !a.isInProgress() && !Boolean.TRUE.equals(a.getVoided()))
                .max(Comparator.comparingInt(Attempt::getAttemptNumber)).orElse(null);
        boolean visible = t.resultsVisible(now());
        return obj("id", t.getId(),
                "title", t.getTitle(),
                "kind", t.getKind(),
                "policy", t.getPolicy(),
                "opensAt", t.getOpensAt(),
                "closesAt", t.getClosesAt(),
                "durationSeconds", t.getDurationSeconds(),
                "state", gate.state(),
                "reason", gate.reason(),
                "canStart", gate.canStart(),
                "attemptsUsed", gate.attemptsUsed(),
                "attemptsAllowed", gate.attemptsAllowed(),
                "resumeAttemptId", gate.resumeAttemptId(),
                "lastAttemptId", latest == null ? null : latest.getId(),
                "lastStatus", latest == null ? null : latest.getStatus(),
                "resultsReleased", visible,
                "lastPercent", latest != null && visible && Kinds.GRADED.equals(latest.getStatus()) ? latest.getPercent() : null);
    }

    private boolean seriesVisible(TestSeries s, Enrolment e) {
        return "PUBLISHED".equals(s.getStatus()) && (s.getBatchId() == null || s.getBatchId().equals(e.getBatchId()));
    }

    // ------------------------------------------------------------------ dashboard

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(User student) {
        Instant now = now();
        List<Enrolment> mine = access.enrolmentsOf(student.getId());
        Map<String, List<Attempt>> myAttempts = attempts.findByUserId(student.getId()).stream()
                .collect(Collectors.groupingBy(Attempt::getTestId));
        Set<String> exempt = exemptions.findByUserId(student.getId()).stream().map(Exemption::getTestId).collect(Collectors.toSet());

        List<Map<String, Object>> courseCards = new ArrayList<>();
        List<Map<String, Object>> seriesCards = new ArrayList<>();
        List<Map<String, Object>> upcoming = new ArrayList<>();
        List<Map<String, Object>> practice = new ArrayList<>();
        Map<String, Assessment> testsById = new LinkedHashMap<>();
        Map<String, Object> resume = null;

        for (Enrolment e : mine) {
            Course course = courses.findById(e.getCourseId()).orElse(null);
            if (course == null) continue;
            Batch batch = e.getBatchId() == null ? null : batches.findById(e.getBatchId()).orElse(null);
            boolean usable = e.isUsable(access.today());
            courseCards.add(obj("courseId", course.getId(), "name", course.getName(), "slug", course.getSlug(),
                    "batch", batch == null ? null : batch.getName(),
                    "access", usable ? "ACTIVE" : e.isExpired(access.today()) ? "EXPIRED" : e.getStatus(),
                    "accessType", e.getAccessType(), "expiresOn", e.getExpiresOn()));

            for (TestSeries s : seriesRepo.findByCourseIdOrderByCreatedAtAsc(course.getId())) {
                if (!seriesVisible(s, e)) continue;
                List<Assessment> inSeries = tests.findBySeriesIdOrderByOpensAtAscCreatedAtAsc(s.getId()).stream()
                        .filter(t -> !"DRAFT".equals(t.getStatus())).toList();
                int done = 0;
                for (Assessment t : inSeries) {
                    testsById.put(t.getId(), t);
                    List<Attempt> mineHere = myAttempts.getOrDefault(t.getId(), List.of());
                    Map<String, Object> card = testCard(t, e, mineHere, exempt.contains(t.getId()));
                    card.put("course", course.getName());
                    card.put("series", s.getTitle());
                    String state = (String) card.get("state");
                    if (mineHere.stream().anyMatch(a -> !a.isInProgress() && !Boolean.TRUE.equals(a.getVoided()))) done++;
                    if ("IN_PROGRESS".equals(state) && resume == null) {
                        Attempt open = mineHere.stream().filter(a -> a.getId().equals(card.get("resumeAttemptId"))).findFirst().orElseThrow();
                        resume = obj("attemptId", open.getId(), "testId", t.getId(), "title", t.getTitle(),
                                "course", course.getName(), "deadlineAt", open.getDeadlineAt());
                    }
                    if (t.isPractice()) {
                        if ("AVAILABLE".equals(state)) practice.add(card);
                    } else if ("UPCOMING".equals(state) || "AVAILABLE".equals(state)) {
                        upcoming.add(card);
                    }
                }
                seriesCards.add(obj("id", s.getId(), "title", s.getTitle(), "courseId", course.getId(),
                        "course", course.getName(), "module", s.getModule(), "topic", s.getTopic(),
                        "total", inSeries.size(), "done", done));
            }
        }
        // What is open now comes before what opens later; within each, the nearest deadline first.
        upcoming.sort(Comparator.comparing((Map<String, Object> c) -> !"AVAILABLE".equals(c.get("state")))
                .thenComparing(c -> {
                    Instant at = (Instant) ("AVAILABLE".equals(c.get("state")) ? c.get("closesAt") : c.get("opensAt"));
                    return at == null ? Instant.MAX : at;
                }));

        List<Attempt> finished = myAttempts.values().stream().flatMap(List::stream)
                .filter(a -> !a.isInProgress() && !Boolean.TRUE.equals(a.getVoided()) && testsById.containsKey(a.getTestId()))
                .sorted(Comparator.comparing(Attempt::getSubmittedAt, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
        List<Map<String, Object>> recent = finished.stream().limit(6).map(a -> {
            Assessment t = testsById.get(a.getTestId());
            boolean visible = t.resultsVisible(now) && Kinds.GRADED.equals(a.getStatus());
            return obj("attemptId", a.getId(), "testId", t.getId(), "title", t.getTitle(), "practice", t.isPractice(),
                    "submittedAt", a.getSubmittedAt(), "resultsReleased", visible,
                    "status", a.getStatus(),
                    "percent", visible ? a.getPercent() : null, "passed", visible ? a.getPassed() : null);
        }).toList();

        return obj("student", me(student),
                "resume", resume,
                "next", upcoming.isEmpty() ? null : upcoming.get(0),
                "upcoming", upcoming.stream().limit(6).toList(),
                "practice", practice.stream().limit(4).toList(),
                "courses", courseCards,
                "series", seriesCards,
                "recent", recent,
                "weakTopics", weakTopics(finished, testsById, now),
                "serverNow", now);
    }

    /** Topics where the student has dropped marks, from results they are already allowed to see. */
    private List<Map<String, Object>> weakTopics(List<Attempt> finished, Map<String, Assessment> testsById, Instant now) {
        Map<String, double[]> byTopic = new LinkedHashMap<>();
        Map<String, String> practiceFor = new LinkedHashMap<>();
        for (Attempt a : finished) {
            Assessment t = testsById.get(a.getTestId());
            if (!t.resultsVisible(now) || !Kinds.GRADED.equals(a.getStatus())) continue;
            Map<String, AttemptAnswer> rows = answers.findByAttemptId(a.getId()).stream()
                    .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x, (x, y) -> x));
            for (Paper.FrozenQuestion q : attemptService.frozenOf(a).allQuestions()) {
                if (q.topic() == null || q.topic().isBlank()) continue;
                AttemptAnswer row = rows.get(q.id());
                double[] sum = byTopic.computeIfAbsent(q.topic(), k -> new double[3]);
                sum[0] += Math.max(0, row == null || row.getAwarded() == null ? 0 : row.getAwarded());
                sum[1] += q.marks();
                sum[2] += 1;
            }
        }
        for (Assessment t : testsById.values()) {
            if (!t.isPractice()) continue;
            for (Paper.Section s : attemptService.configOf(t).sectionsOrEmpty()) {
                if (s.title() != null) practiceFor.putIfAbsent(s.title().toLowerCase(java.util.Locale.ROOT), t.getId());
            }
        }
        return byTopic.entrySet().stream()
                .map(e -> obj("topic", e.getKey(), "accuracy", Scoring.round(e.getValue()[1] <= 0 ? 0 : 100 * e.getValue()[0] / e.getValue()[1]),
                        "questions", (int) e.getValue()[2],
                        "practiceTestId", practiceFor.get(e.getKey().toLowerCase(java.util.Locale.ROOT))))
                .filter(m -> (double) m.get("accuracy") < 60)
                .sorted(Comparator.comparingDouble(m -> (double) m.get("accuracy")))
                .limit(5).toList();
    }

    // ------------------------------------------------------------------ course page

    @Transactional(readOnly = true)
    public Map<String, Object> course(User student, String courseIdOrSlug) {
        Course course = courses.findById(courseIdOrSlug).or(() -> courses.findBySlug(courseIdOrSlug)).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That course does not exist."));
        Enrolment e = access.requireEnrolment(student.getId(), course.getId());
        Map<String, List<Attempt>> myAttempts = attempts.findByUserId(student.getId()).stream()
                .collect(Collectors.groupingBy(Attempt::getTestId));
        Set<String> exempt = exemptions.findByUserId(student.getId()).stream().map(Exemption::getTestId).collect(Collectors.toSet());
        Batch batch = e.getBatchId() == null ? null : batches.findById(e.getBatchId()).orElse(null);

        List<Map<String, Object>> series = new ArrayList<>();
        for (TestSeries s : seriesRepo.findByCourseIdOrderByCreatedAtAsc(course.getId())) {
            if (!seriesVisible(s, e)) continue;
            List<Map<String, Object>> cards = tests.findBySeriesIdOrderByOpensAtAscCreatedAtAsc(s.getId()).stream()
                    .filter(t -> !"DRAFT".equals(t.getStatus()))
                    .map(t -> testCard(t, e, myAttempts.getOrDefault(t.getId(), List.of()), exempt.contains(t.getId())))
                    .toList();
            series.add(obj("id", s.getId(), "title", s.getTitle(), "description", s.getDescription(),
                    "module", s.getModule(), "topic", s.getTopic(), "difficulty", s.getDifficulty(), "tests", cards));
        }
        return obj("courseId", course.getId(), "name", course.getName(), "slug", course.getSlug(),
                "batch", batch == null ? null : batch.getName(), "batchId", e.getBatchId(),
                "access", e.isUsable(access.today()) ? "ACTIVE" : e.isExpired(access.today()) ? "EXPIRED" : e.getStatus(),
                "accessType", e.getAccessType(), "series", series, "serverNow", now());
    }

    // ------------------------------------------------------------------ before the test starts

    @Transactional(readOnly = true)
    public Map<String, Object> testDetails(User student, String testId) {
        Assessment t = attemptService.requireVisibleTest(student.getId(), testId);
        Enrolment e = access.requireEnrolment(student.getId(), t.getCourseId());
        Paper.Config config = attemptService.configOf(t);
        List<Attempt> mine = attempts.findByTestIdAndUserIdOrderByAttemptNumberAsc(testId, student.getId());
        boolean exempt = exemptions.findByTestIdAndUserId(testId, student.getId()).isPresent();
        Course course = courses.findById(t.getCourseId()).orElse(null);
        TestSeries series = seriesRepo.findById(t.getSeriesId()).orElse(null);

        double total = 0;
        int count = 0;
        boolean negative = false, manual = false;
        List<Map<String, Object>> sections = new ArrayList<>();
        for (Paper.Section s : config.sectionsOrEmpty()) {
            double marks = 0;
            int n = 0;
            for (Paper.Item item : s.items() == null ? List.<Paper.Item>of() : s.items()) {
                marks += item.marks() == null ? 1 : item.marks();
                negative |= item.negative() != null && item.negative() > 0;
                n++;
            }
            // A "solve any N" section is worth N questions, not all of them.
            if (s.best() > 0 && n > 0) marks = marks / n * s.best();
            total += marks;
            count += n;
            sections.add(obj("title", s.title(), "questions", n, "marks", Scoring.round(marks),
                    "mandatory", Boolean.TRUE.equals(s.mandatory()), "countBest", s.best() == 0 ? null : s.best()));
        }
        Map<String, Object> card = testCard(t, e, mine, exempt);
        card.putAll(obj(
                "course", course == null ? null : course.getName(),
                "courseId", t.getCourseId(),
                "series", series == null ? null : series.getTitle(),
                "seriesId", t.getSeriesId(),
                "syllabus", config.syllabus(),
                "allowedTools", config.allowedTools(),
                "integrityRules", config.integrityRules(),
                "camera", !t.isPractice() && config.cameraOn(),
                "sections", sections,
                "questions", count,
                "totalMarks", Scoring.round(total),
                "negativeMarking", negative,
                "passPercent", config.passPercentOr(40),
                "rankingPolicy", t.isPractice() ? "UNRANKED" : config.bestAttempt() ? "BEST" : "FIRST",
                "releaseAt", t.getReleaseAt(),
                "strikeThreshold", config.flagAt(),
                "autoSubmitAt", t.isPractice() ? 0 : config.autoSubmitAt(),
                "autoSubmitOnStrikes", !t.isPractice() && config.autoSubmitAt() > 0,
                "lateStartRule", "If you start late, the test still ends at the closing time, so you get less time.",
                "labs", attemptService.labTypesOf(t),
                "attempts", mine.stream().filter(a -> !Boolean.TRUE.equals(a.getVoided())).map(a -> obj(
                        "id", a.getId(), "number", a.getAttemptNumber(), "status", a.getStatus(),
                        "submittedAt", a.getSubmittedAt(), "receiptId", a.getReceiptId())).toList(),
                "serverNow", now()));
        return card;
    }

    // ------------------------------------------------------------------ the paper

    /** The attempt for the exam screen. Carries no key, no explanation and no marks awarded. */
    @Transactional(readOnly = true)
    public Map<String, Object> paper(Attempt a) {
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        Paper.Config config = attemptService.configOf(t);
        Map<String, Object> saved = new LinkedHashMap<>();
        for (AttemptAnswer row : answers.findByAttemptId(a.getId())) {
            saved.put(row.getQuestionId(), obj("revision", row.getRevision(),
                    "response", Json.read(row.getResponse(), Paper.Response.class),
                    "flagged", Boolean.TRUE.equals(row.getFlagged()), "visited", Boolean.TRUE.equals(row.getVisited()),
                    "savedAt", row.getSavedAt(), "submittedAt", row.getSubmittedAt(),
                    "submissions", row.getSubmissions() == null ? 0 : row.getSubmissions()));
        }
        return obj("attemptId", a.getId(),
                "status", a.getStatus(),
                "lease", a.getLeaseId(),
                "test", obj("id", t.getId(), "title", t.getTitle(), "kind", t.getKind(), "policy", t.getPolicy(),
                        "courseId", t.getCourseId(), "allowedTools", config.allowedTools(),
                        "strikeThreshold", config.flagAt(), "autoSubmitAt", t.isPractice() ? 0 : config.autoSubmitAt(),
                        "camera", !t.isPractice() && config.cameraOn()),
                "sections", attemptService.frozenOf(a).sections(),
                // Sections with their own limit: when each closes, on the server's clock.
                "sectionTimers", attemptService.sectionView(a, attemptService.frozenOf(a), now()),
                "clipboardAllowed", Boolean.TRUE.equals(a.getClipboardAllowed()),
                "bookmarks", extras.bookmarked(a.getUserId()),
                "hints", extras.hintsOn(a, t),
                "answers", saved,
                "startedAt", a.getStartedAt(),
                "deadlineAt", a.getDeadlineAt(),
                "serverNow", now(),
                "strikes", a.getStrikes(),
                "receiptId", a.getReceiptId(),
                "submittedAt", a.getSubmittedAt());
    }

    public Map<String, Object> receipt(Attempt a) {
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        return obj("attemptId", a.getId(), "testId", t.getId(), "title", t.getTitle(),
                "receiptId", a.getReceiptId(), "submittedAt", a.getSubmittedAt(),
                "finalizedBy", a.getFinalizedBy(), "status", a.getStatus(),
                "resultsReleased", t.resultsVisible(now()), "releaseAt", t.getReleaseAt(), "practice", t.isPractice());
    }

    // ------------------------------------------------------------------ results

    @Transactional(readOnly = true)
    public Map<String, Object> result(User student, String attemptId) {
        Attempt a = attemptService.requireOwn(student, attemptId);
        if (a.isInProgress()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This attempt has not been submitted yet.");
        }
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        Paper.Config config = attemptService.configOf(t);
        Instant now = now();
        Map<String, Object> out = receipt(a);
        out.put("attemptNumber", a.getAttemptNumber());
        out.put("courseId", t.getCourseId());
        out.put("seriesId", t.getSeriesId());
        out.put("voided", Boolean.TRUE.equals(a.getVoided()));
        if (!t.resultsVisible(now)) {
            // Held back: the student learns that it arrived and when to look again, nothing more.
            out.put("released", false);
            return out;
        }
        boolean graded = Kinds.GRADED.equals(a.getStatus());
        // Solutions wait until nobody can still sit the same paper.
        boolean solutions = config.solutions() && (t.isPractice() || t.isClosed(now));
        Map<String, Paper.Key> keys = attemptService.keysOf(a);
        Map<String, AttemptAnswer> rows = answers.findByAttemptId(a.getId()).stream()
                .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x, (x, y) -> x));

        Map<String, double[]> topics = new LinkedHashMap<>();
        Map<String, Long> timeSpent = attemptService.timePerSection(a);
        List<Map<String, Object>> sections = new ArrayList<>();
        for (Paper.FrozenSection s : attemptService.frozenOf(a).sections()) {
            List<Map<String, Object>> qs = new ArrayList<>();
            double got = 0, max = 0;
            for (Paper.FrozenQuestion q : s.questions()) {
                AttemptAnswer row = rows.get(q.id());
                double awarded = row == null || row.getAwarded() == null ? 0 : row.getAwarded();
                String grading = row == null || row.getGrading() == null ? Scoring.AUTO : row.getGrading();
                boolean lab = Kinds.LAB_TYPES.contains(q.type());
                // For a lab question the answer shown is the one that was marked.
                Paper.Response response = row == null ? null : lab ? AttemptService.counted(row) : Json.read(row.getResponse(), Paper.Response.class);
                boolean waiting = Scoring.NEEDS_REVIEW.equals(grading) || Kinds.GRADING_QUEUED.equals(grading);
                boolean answered = response != null && !response.isBlank();
                Paper.Key key = keys.get(q.id());
                got += awarded;
                max += q.marks();
                String topic = q.topic() == null || q.topic().isBlank() ? "General" : q.topic();
                double[] sum = topics.computeIfAbsent(topic, k -> new double[2]);
                sum[0] += Math.max(0, awarded);
                sum[1] += q.marks();
                qs.add(obj("id", q.id(), "type", q.type(), "title", q.title(), "topic", topic, "body", q.body(),
                        "marks", q.marks(), "negative", q.negative(),
                        "awarded", waiting ? null : awarded,
                        "grading", grading,
                        "outcome", waiting ? "PENDING" : !answered ? "SKIPPED"
                                : awarded >= q.marks() ? "CORRECT" : awarded > 0 ? "PARTIAL" : "WRONG",
                        "lab", lab && row != null ? Json.read(row.getAutoFeedback(), Map.class) : null,
                        "reference", !solutions || key == null ? null
                                : key.code() != null ? key.code().reference() : key.sql() != null ? Map.of("sql", key.sql().reference()) : null,
                        "response", response,
                        "feedback", row == null ? null : row.getFeedback(),
                        "correct", solutions && key != null ? obj("correct", key.correct(), "value", key.value(),
                                "tolerance", key.tolerance(), "accepted", key.accepted()) : null,
                        "explanation", solutions && key != null ? key.explanation() : null));
            }
            if (s.best() > 0) {
                // Only the best answers count, as in the total.
                List<Double> each = s.questions().stream().map(q -> { AttemptAnswer r = rows.get(q.id()); return r == null || r.getAwarded() == null ? 0.0 : r.getAwarded(); })
                        .sorted(java.util.Comparator.reverseOrder()).toList();
                got = each.subList(0, s.best()).stream().mapToDouble(Double::doubleValue).sum();
                max = max / s.questions().size() * s.best();
            }
            sections.add(obj("title", s.title(), "awarded", Scoring.round(got), "max", Scoring.round(max),
                    "seconds", timeSpent.get(s.id()), "questions", qs, "countBest", s.best() == 0 ? null : s.best()));
        }
        out.put("released", true);
        out.put("score", a.getScore());
        out.put("maxScore", a.getMaxScore());
        out.put("percent", a.getPercent());
        out.put("passed", graded ? a.getPassed() : null);
        out.put("passPercent", config.passPercentOr(40));
        out.put("solutionsShown", solutions);
        out.put("sections", sections);
        out.put("topics", topics.entrySet().stream().map(e -> obj("topic", e.getKey(),
                "awarded", Scoring.round(e.getValue()[0]), "max", Scoring.round(e.getValue()[1]),
                "accuracy", Scoring.round(e.getValue()[1] <= 0 ? 0 : 100 * e.getValue()[0] / e.getValue()[1]))).toList());
        out.put("history", changes.findByAttemptIdOrderByAtAsc(a.getId()).stream()
                .filter(c -> !"MANUAL_MARK".equals(c.getKind()))
                .map(c -> obj("at", c.getAt(), "kind", c.getKind(), "oldScore", c.getOldScore(),
                        "newScore", c.getNewScore(), "reason", c.getReason())).toList());
        boolean counts = !t.isPractice() && !Boolean.TRUE.equals(a.getVoided())
                && a.getId().equals(java.util.Optional.ofNullable(leaderboards.rankedAttempt(t,
                        attempts.findByTestIdAndUserIdOrderByAttemptNumberAsc(t.getId(), student.getId())))
                        .map(Attempt::getId).orElse(null));
        out.put("reviews", extras.reviewsOf(a.getId()));
        out.put("bookmarks", extras.bookmarked(student.getId()));
        out.put("ranked", counts);
        out.put("rank", counts ? leaderboards.forTest(t, student.getId(), null) : null);
        out.put("batchRank", counts && a.getBatchId() != null ? leaderboards.forTest(t, student.getId(), a.getBatchId()) : null);
        return out;
    }

    // ------------------------------------------------------------------ rankings pages

    @Transactional(readOnly = true)
    public Map<String, Object> rankings(User student, String courseIdOrSlug) {
        Course course = courses.findById(courseIdOrSlug).or(() -> courses.findBySlug(courseIdOrSlug)).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That course does not exist."));
        Enrolment e = access.requireEnrolment(student.getId(), course.getId());
        List<Map<String, Object>> series = new ArrayList<>();
        List<Assessment> all = new ArrayList<>();
        for (TestSeries s : seriesRepo.findByCourseIdOrderByCreatedAtAsc(course.getId())) {
            if (!seriesVisible(s, e)) continue;
            List<Assessment> inSeries = tests.findBySeriesIdOrderByOpensAtAscCreatedAtAsc(s.getId());
            all.addAll(inSeries);
            series.add(obj("id", s.getId(), "title", s.getTitle(),
                    "course", leaderboards.forTests(inSeries, course.getId(), s.getBatchId(), student.getId(), null),
                    "batch", e.getBatchId() == null ? null
                            : leaderboards.forTests(inSeries, course.getId(), s.getBatchId(), student.getId(), e.getBatchId())));
        }
        return obj("courseId", course.getId(), "name", course.getName(),
                "overall", leaderboards.forTests(all, course.getId(), null, student.getId(), null),
                "overallBatch", e.getBatchId() == null ? null
                        : leaderboards.forTests(all, course.getId(), null, student.getId(), e.getBatchId()),
                "series", series);
    }
}
