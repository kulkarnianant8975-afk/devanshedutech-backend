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
