package com.devanshedutech.portal.service;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Bookmark;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.PortalNotice;
import com.devanshedutech.portal.model.ReviewRequest;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.BookmarkRepository;
import com.devanshedutech.portal.repo.PortalNoticeRepository;
import com.devanshedutech.portal.repo.ReviewRequestRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** The smaller things around a test: notices, bookmarks, hints in practice, the review list and review requests. */
@Service
public class StudentExtras {

    static final int MAX_REVIEWS_PER_ATTEMPT = 5;

    private final PortalAccess access;
    private final AttemptService attemptService;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final AssessmentRepository tests;
    private final PortalNoticeRepository notices;
    private final BookmarkRepository bookmarks;
    private final ReviewRequestRepository reviews;

    public StudentExtras(PortalAccess access, AttemptService attemptService, AttemptRepository attempts,
                         AttemptAnswerRepository answers, AssessmentRepository tests, PortalNoticeRepository notices,
                         BookmarkRepository bookmarks, ReviewRequestRepository reviews) {
        this.access = access;
        this.attemptService = attemptService;
        this.attempts = attempts;
        this.answers = answers;
        this.tests = tests;
        this.notices = notices;
        this.bookmarks = bookmarks;
        this.reviews = reviews;
    }

    private static Map<String, Object> obj(Object... pairs) {
        return StudentViews.obj(pairs);
    }

    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.repo.StudentProfileRepository profiles;
    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.repo.EnrolmentRepository enrolments;
    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.repository.CourseRepository courses;
    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.repository.BatchRepository batches;
    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.repository.LeadRepository leads;

    // ------------------------------------------------------------------ profile

    /**
     * The student's own page: who they are on our records, what they are enrolled in, and how
     * they are doing. Read-only: details are corrected at the office, where they are checked.
     * Scores count only from results that have been released, so this page can never show a
     * mark before the result itself does.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> profile(User student) {
        Instant now = now();
        var profile = profiles.findById(student.getId()).orElse(null);
        var lead = profile == null || profile.getLeadId() == null ? null : leads.findById(profile.getLeadId()).orElse(null);

        List<Map<String, Object>> mine = new ArrayList<>();
        for (var e : enrolments.findByUserId(student.getId())) {
            if ("REVOKED".equals(e.getStatus())) continue;
            var course = courses.findById(e.getCourseId()).orElse(null);
            var batch = e.getBatchId() == null ? null : batches.findById(e.getBatchId()).orElse(null);
            mine.add(obj("courseId", e.getCourseId(), "name", course == null ? "Course" : course.getName().trim(),
                    "duration", course == null ? null : course.getDuration(), "level", course == null ? null : course.getLevel(),
                    "batch", batch == null ? null : batch.getName(), "batchTiming", batch == null ? null : batch.getTiming(),
                    "batchStarts", batch == null ? null : batch.getStartDate(),
                    "access", e.isExpired(access.today()) ? "EXPIRED" : e.getStatus(), "accessType", e.getAccessType(),
                    "expiresOn", e.getExpiresOn(), "since", e.getCreatedAt()));
        }

        Map<String, Assessment> testCache = new LinkedHashMap<>();
        int tests = 0, practice = 0, passed = 0, waiting = 0;
        double sum = 0, best = -1;
        int scored = 0;
        Instant last = null;
        for (Attempt a : attempts.findByUserId(student.getId())) {
            if (a.isInProgress() || Boolean.TRUE.equals(a.getVoided())) continue;
            Assessment t = testCache.computeIfAbsent(a.getTestId(), id -> tests_(id));
            if (t == null) continue;
            if (a.getSubmittedAt() != null && (last == null || a.getSubmittedAt().isAfter(last))) last = a.getSubmittedAt();
            if (t.isPractice()) { practice++; continue; }
            tests++;
            if (!t.resultsVisible(now) || !Kinds.GRADED.equals(a.getStatus())) { waiting++; continue; }
            double percent = a.getPercent() == null ? 0 : a.getPercent();
            sum += percent;
            scored++;
            best = Math.max(best, percent);
            if (Boolean.TRUE.equals(a.getPassed())) passed++;
        }

        String email = student.getEmail();
        return obj("name", student.displayNameOrEmail(),
                "email", email == null || email.endsWith(".invalid") ? null : email,
                "mobile", profile == null ? null : profile.getPhone(),
                "alias", profile == null ? null : profile.getAlias(),
                "memberSince", profile == null ? null : profile.getCreatedAt(),
                "education", lead == null ? null : blankToNull(lead.getEducation()),
                "city", lead == null ? null : blankToNull(lead.getCityName()),
                "courses", mine,
                "stats", obj("tests", tests, "practice", practice, "resultsOut", scored, "resultsWaiting", waiting,
                        "average", scored == 0 ? null : Scoring.round(sum / scored), "best", best < 0 ? null : best,
                        "passed", passed, "lastActivity", last, "bookmarks", bookmarks.findByUserIdOrderByCreatedAtDesc(student.getId()).size()));
    }

    private Assessment tests_(String id) { return tests.findById(id).orElse(null); }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private Instant now() { return access.clock().instant(); }

    // ------------------------------------------------------------------ notices

    public Map<String, Object> notices(User student) {
        List<PortalNotice> latest = notices.findTop20ByUserIdOrderByCreatedAtDesc(student.getId());
        return obj("unread", notices.countByUserIdAndReadAtIsNull(student.getId()),
                "items", latest.stream().map(n -> obj("id", n.getId(), "kind", n.getKind(), "title", n.getTitle(),
                        "body", n.getBody(), "link", n.getLink(), "createdAt", n.getCreatedAt(), "read", n.getReadAt() != null)).toList());
    }

    @Transactional
    public void markNoticesRead(User student) {
        Instant now = now();
        List<PortalNotice> unread = notices.findByUserIdAndReadAtIsNull(student.getId());
        unread.forEach(n -> n.setReadAt(now));
        notices.saveAll(unread);
    }

    // ------------------------------------------------------------------ bookmarks

    public Set<String> bookmarked(String userId) {
        return bookmarks.findByUserIdOrderByCreatedAtDesc(userId).stream().map(Bookmark::getQuestionId).collect(Collectors.toSet());
    }

    @Transactional
    public boolean setBookmark(User student, String attemptId, String questionId, boolean on) {
        Attempt a = attemptService.requireOwn(student, attemptId);
        if (attemptService.frozenOf(a).allQuestions().stream().noneMatch(q -> q.id().equals(questionId))) {
            throw new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That question is not on this paper.");
        }
        Bookmark existing = bookmarks.findByUserIdAndQuestionId(student.getId(), questionId).orElse(null);
        if (on && existing == null) {
            bookmarks.save(Bookmark.builder().id(UUID.randomUUID().toString()).userId(student.getId())
                    .questionId(questionId).attemptId(attemptId).createdAt(now()).build());
        } else if (!on && existing != null) {
            bookmarks.delete(existing);
        }
        return on;
    }

    // ------------------------------------------------------------------ hints

    /** Questions on this paper that have a hint to offer. Only practice offers hints. */
    public List<String> hintsOn(Attempt a, Assessment t) {
        if (!t.isPractice()) return List.of();
        return attemptService.keysOf(a).entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue().hint() != null && !e.getValue().hint().isBlank())
                .map(Map.Entry::getKey).toList();
    }

    public Map<String, Object> hint(User student, String attemptId, String lease, String questionId) {
        Attempt a = attemptService.requireWritable(student, attemptId, lease);
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        if (!t.isPractice()) {
            throw new PortalProblem(HttpStatus.FORBIDDEN, "NOT_AVAILABLE", "Hints are available in practice only.");
        }
        Paper.Key key = attemptService.keysOf(a).get(questionId);
        String hint = key == null ? null : key.hint();
        return obj("questionId", questionId, "hint", hint == null || hint.isBlank() ? null : hint);
    }

    // ------------------------------------------------------------------ the review list

    /** Bookmarked questions, and questions that lost marks in results that are out. */
    @Transactional(readOnly = true)
    public Map<String, Object> reviewList(User student) {
        Instant now = now();
        Map<String, Assessment> testCache = new LinkedHashMap<>();
        List<Attempt> mine = attempts.findByUserId(student.getId()).stream()
                .filter(a -> !a.isInProgress() && !Boolean.TRUE.equals(a.getVoided()))
                .sorted(Comparator.comparing(Attempt::getSubmittedAt, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
        Map<String, Attempt> attemptById = mine.stream().collect(Collectors.toMap(Attempt::getId, a -> a));

        List<Map<String, Object>> mistakes = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Attempt a : mine.stream().limit(15).toList()) {
            Assessment t = testCache.computeIfAbsent(a.getTestId(), id -> tests.findById(id).orElse(null));
            if (t == null || !t.resultsVisible(now)) continue;
            Map<String, AttemptAnswer> rows = answers.findByAttemptId(a.getId()).stream()
                    .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x, (x, y) -> x));
            for (Paper.FrozenQuestion q : attemptService.frozenOf(a).allQuestions()) {
                AttemptAnswer row = rows.get(q.id());
                String grading = row == null ? null : row.getGrading();
                if (Scoring.NEEDS_REVIEW.equals(grading) || Kinds.GRADING_QUEUED.equals(grading)) continue;
                double awarded = row == null || row.getAwarded() == null ? 0 : row.getAwarded();
                if (awarded >= q.marks() || !seen.add(q.id())) continue;
                mistakes.add(obj("questionId", q.id(), "attemptId", a.getId(), "test", t.getTitle(), "title", label(q),
                        "topic", q.topic(), "type", q.type(), "awarded", awarded, "marks", q.marks(),
                        "outcome", row == null || row.getResponse() == null ? "SKIPPED" : awarded > 0 ? "PARTIAL" : "WRONG"));
                if (mistakes.size() >= 60) break;
            }
            if (mistakes.size() >= 60) break;
        }

        List<Map<String, Object>> marked = new ArrayList<>();
        for (Bookmark b : bookmarks.findByUserIdOrderByCreatedAtDesc(student.getId())) {
            Attempt a = attemptById.get(b.getAttemptId());
            if (a == null) continue;   // still being sat, or voided: nothing to open yet
            Assessment t = testCache.computeIfAbsent(a.getTestId(), id -> tests.findById(id).orElse(null));
            if (t == null) continue;
            Paper.FrozenQuestion q = attemptService.frozenOf(a).allQuestions().stream().filter(x -> x.id().equals(b.getQuestionId())).findFirst().orElse(null);
            if (q == null) continue;
            marked.add(obj("questionId", q.id(), "attemptId", a.getId(), "test", t.getTitle(), "title", label(q),
                    "topic", q.topic(), "type", q.type(), "resultsOut", t.resultsVisible(now), "createdAt", b.getCreatedAt()));
        }
        return obj("bookmarks", marked, "mistakes", mistakes);
    }

    private static String label(Paper.FrozenQuestion q) {
        if (q.title() != null && !q.title().isBlank()) return q.title();
        String prompt = q.body() == null || q.body().prompt() == null ? "" : q.body().prompt().strip();
        return prompt.length() > 90 ? prompt.substring(0, 90) + "…" : prompt;
    }

    // ------------------------------------------------------------------ asking for a review

    public List<Map<String, Object>> reviewsOf(String attemptId) {
        return reviews.findByAttemptIdOrderByCreatedAtAsc(attemptId).stream().map(r -> obj("id", r.getId(),
                "questionId", r.getQuestionId(), "message", r.getMessage(), "status", r.getStatus(), "reply", r.getReply(),
                "createdAt", r.getCreatedAt(), "handledAt", r.getHandledAt())).toList();
    }

    @Transactional
    public Map<String, Object> askReview(User student, String attemptId, String questionId, String message) {
        Attempt a = attemptService.requireOwn(student, attemptId);
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        if (a.isInProgress() || !t.resultsVisible(now())) {
            throw new PortalProblem(HttpStatus.CONFLICT, "NOT_AVAILABLE", "You can ask for a review once results are out.");
        }
        String text = message == null ? "" : message.strip();
        if (text.length() < 10) throw new PortalProblem(HttpStatus.BAD_REQUEST, "INVALID", "Say what should be looked at, in a sentence or two.");
        if (text.length() > 2000) throw new PortalProblem(HttpStatus.BAD_REQUEST, "INVALID", "Keep the request under 2,000 characters.");
        String question = questionId == null || questionId.isBlank() ? null : questionId;
        if (question != null && attemptService.frozenOf(a).allQuestions().stream().noneMatch(q -> q.id().equals(question))) {
            throw new PortalProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "That question is not on this paper.");
        }
        List<ReviewRequest> existing = reviews.findByAttemptIdOrderByCreatedAtAsc(attemptId);
        if (existing.stream().anyMatch(r -> "OPEN".equals(r.getStatus()) && java.util.Objects.equals(r.getQuestionId(), question))) {
            throw new PortalProblem(HttpStatus.CONFLICT, "LIMIT", "You already have an open request about this. Your instructor will reply.");
        }
        if (existing.size() >= MAX_REVIEWS_PER_ATTEMPT) {
            throw new PortalProblem(HttpStatus.CONFLICT, "LIMIT", "You have reached the limit of review requests for this test. Speak to your instructor.");
        }
        ReviewRequest r = reviews.save(ReviewRequest.builder().id(UUID.randomUUID().toString()).attemptId(attemptId).testId(t.getId())
                .courseId(t.getCourseId()).userId(student.getId()).questionId(question).message(text).status("OPEN").createdAt(now()).build());
        return obj("id", r.getId(), "status", r.getStatus());
    }
}
