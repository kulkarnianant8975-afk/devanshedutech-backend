package com.devanshedutech.portal.web;

import com.devanshedutech.model.Permission;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Accommodation;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.ReviewRequest;
import com.devanshedutech.portal.repo.AccommodationRepository;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.ReviewRequestRepository;
import com.devanshedutech.portal.service.Analytics;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.Notifier;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.QuestionImport;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.repository.UserRepository;
import com.devanshedutech.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What staff look at after and around a test: analytics, the results export, who has not
 * started, review requests, approved adjustments and the question import. Scoped to the
 * courses a member of staff teaches, exactly as the rest of the staff API is.
 */
@RestController
@RequestMapping("/api/portal/admin")
@PreAuthorize("hasAuthority('PERM_ASSESSMENT_VIEW')")
public class StaffInsightsController {

    private final PortalAccess access;
    private final Analytics analytics;
    private final QuestionImport importer;
    private final Notifier notifier;
    private final AttemptService attemptService;
    private final StudentAccounts accounts;
    private final AuditService audit;
    private final AssessmentRepository tests;
    private final AttemptRepository attempts;
    private final ReviewRequestRepository reviews;
    private final AccommodationRepository accommodations;
    private final EnrolmentRepository enrolments;
    private final UserRepository users;

    public StaffInsightsController(PortalAccess access, Analytics analytics, QuestionImport importer, Notifier notifier,
                                   AttemptService attemptService, StudentAccounts accounts, AuditService audit,
                                   AssessmentRepository tests, AttemptRepository attempts, ReviewRequestRepository reviews,
                                   AccommodationRepository accommodations, EnrolmentRepository enrolments, UserRepository users) {
        this.access = access;
        this.analytics = analytics;
        this.importer = importer;
        this.notifier = notifier;
        this.attemptService = attemptService;
        this.accounts = accounts;
        this.audit = audit;
        this.tests = tests;
        this.attempts = attempts;
        this.reviews = reviews;
        this.accommodations = accommodations;
        this.enrolments = enrolments;
        this.users = users;
    }

    private static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    private Assessment testFor(Authentication auth, Permission permission, String testId) {
        Assessment t = tests.findById(testId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That test no longer exists."));
        access.requireCourse(auth, permission, t.getCourseId());
        return t;
    }

    // ------------------------------------------------------------------ after a test

    @GetMapping("/tests/{id}/analytics")
    public Map<String, Object> testAnalytics(@PathVariable String id, Authentication auth) {
        return analytics.forTest(testFor(auth, Permission.ASSESSMENT_VIEW, id));
    }

    @GetMapping("/tests/{id}/not-started")
    public List<Map<String, Object>> notStarted(@PathVariable String id, Authentication auth) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_VIEW, id);
        return analytics.notStarted(t, access.batchScope(auth, t.getCourseId()));
    }

    /** The results as a spreadsheet file. Recorded in the audit log, since it carries students' marks out. */
    @GetMapping("/tests/{id}/export.csv")
    public ResponseEntity<byte[]> export(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_GRADE, id);
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_GRADE);
        String csv = analytics.exportCsv(t, access.batchScope(auth, t.getCourseId()));
        audit.record(actor, "PORTAL_RESULTS_EXPORTED", "TEST", id, t.getTitle(), request);
        String name = t.getTitle().replaceAll("[^A-Za-z0-9]+", "-").replaceAll("(^-|-$)", "");
        // The byte-order mark makes Excel read the file as UTF-8, so names in Devanagari stay readable.
        byte[] body = ("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + (name.isEmpty() ? "results" : name) + "-results.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(body);
    }

    // ------------------------------------------------------------------ ready-made practice

    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.service.SampleContent samples;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.service.ThirtyDayPack thirtyDay;

    /** The ready-made sets a course can be given with one press, and whether it has each. */
    @GetMapping("/courses/{courseId}/packs")
    public List<Map<String, Object>> packs(@PathVariable String courseId, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, courseId);
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(obj("id", "sample", "title", "Sample tests",
                "about", "A practice set, a short quiz with one written answer to mark, and a coding lab. For seeing how the portal looks to a student.",
                "state", samples.state(courseId)));
        if (thirtyDay.available()) {
            out.add(obj("id", "thirty-day", "title", "30-day data practice",
                    "about", "Built on the course datasets: a basics check, two SQL labs (customers and orders; messy data and an A/B test) and two projects (house rent, telecom churn).",
                    "state", thirtyDay.state(courseId)));
        }
        return out;
    }

    /** Adds a ready-made set to a course. Lab questions are checked in the runner on the way, so this can take a minute. */
    @PostMapping("/courses/{courseId}/packs/{pack}")
    public Map<String, Object> addPack(@PathVariable String courseId, @PathVariable String pack, Authentication auth, HttpServletRequest request) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, courseId);
        List<String> made = switch (pack) {
            case "sample" -> samples.add(courseId, actor.getId());
            case "thirty-day" -> thirtyDay.add(courseId, actor.getId());
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such set.");
        };
        audit.record(actor, "PORTAL_PACK_ADDED", "COURSE", courseId, pack + ": " + String.join("; ", made), request);
        return obj("pack", pack, "result", made);
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/courses/{courseId}/packs/{pack}")
    public Map<String, Object> hidePack(@PathVariable String courseId, @PathVariable String pack, Authentication auth, HttpServletRequest request) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, courseId);
        switch (pack) {
            case "sample" -> samples.hide(courseId, actor.getId());
            case "thirty-day" -> thirtyDay.hide(courseId, actor.getId());
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such set.");
        }
        audit.record(actor, "PORTAL_PACK_HIDDEN", "COURSE", courseId, pack, request);
        return obj("pack", pack, "state", "HIDDEN");
    }

    // ------------------------------------------------------------------ question import

    public record ImportRequest(String courseId, String csv, Boolean commit) {}

    @PostMapping("/questions/import")
    public QuestionImport.Result importQuestions(@RequestBody ImportRequest body, Authentication auth, HttpServletRequest request) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        if (body.csv() == null || body.csv().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a CSV file first.");
        if (body.csv().length() > 1_000_000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That file is too large. Import up to 500 questions at a time.");
        boolean commit = Boolean.TRUE.equals(body.commit());
        QuestionImport.Result result = importer.run(body.courseId(), body.csv(), commit, actor.getId());
        if (commit) audit.record(actor, "PORTAL_QUESTIONS_IMPORTED", "COURSE", body.courseId(), result.saved() + " question(s)", request);
        return result;
    }

    // ------------------------------------------------------------------ adding a student directly

    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.repository.BatchRepository batchRepo;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.repository.CourseRepository courseRepo;
    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.repo.StudentProfileRepository profileRepo;

    public record DirectStudent(String name, String mobile, String email, String courseId, String batchId, String newBatchName,
                                String password, Boolean mustChangePassword) {}

    /**
     * Adds a student from one small form: name, a mobile number or email to sign in with, and
     * optionally a batch (an existing one, or a new one named here). The student need not be in
     * the CRM. Someone who already has a portal login is simply added to this course.
     */
    @PostMapping("/students/new")
    @Transactional
    public Map<String, Object> addStudent(@RequestBody DirectStudent body, Authentication auth, HttpServletRequest request) {
        String courseId = body.courseId() == null ? "" : body.courseId();
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, courseId);
        var course = courseRepo.findById(courseId).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a course."));

        String batchId = body.batchId() == null || body.batchId().isBlank() ? null : body.batchId();
        String newBatch = body.newBatchName() == null ? "" : body.newBatchName().trim();
        if (!newBatch.isEmpty()) {
            if (newBatch.length() > 60) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the batch name under 60 characters.");
            // A batch of that name on this course is reused rather than made twice.
            var same = batchRepo.findAllByOrderByStartDateAsc().stream()
                    .filter(b -> courseId.equals(b.getCourseId()) && newBatch.equalsIgnoreCase(b.getName())).findFirst();
            // RUNNING, not OPEN: a batch made here is one students are already in, so the CRM's
            // follow-up messages never offer it to enquiries as an upcoming intake.
            batchId = same.orElseGet(() -> batchRepo.save(com.devanshedutech.model.Batch.builder().id(UUID.randomUUID().toString())
                    .courseId(courseId).courseName(course.getName()).name(newBatch).startDate(access.today()).status("RUNNING").build())).getId();
            if (same.isEmpty()) audit.record(actor, "PORTAL_BATCH_CREATED", "COURSE", courseId, newBatch, request);
        }

        User existing = accounts.findStudent(body.mobile(), body.email()).orElse(null);
        if (existing != null) {
            accounts.enrol(existing.getId(), courseId, batchId, "PAID", "ACTIVE", null, actor.getId());
            audit.record(actor, "PORTAL_ENROLMENT_SAVED", "USER", existing.getId(), "Added to course " + courseId, request);
            return obj("userId", existing.getId(), "name", existing.displayNameOrEmail(), "existing", true, "batchId", batchId);
        }
        boolean mustChange = !Boolean.FALSE.equals(body.mustChangePassword());
        StudentAccounts.Created created = accounts.createDirect(body.name(), body.mobile(), body.email(), body.password(), mustChange, actor.getId());
        accounts.enrol(created.user().getId(), courseId, batchId, "PAID", "ACTIVE", null, actor.getId());
        audit.record(actor, "PORTAL_STUDENT_CREATED", "USER", created.user().getId(), "Portal login for " + created.user().displayNameOrEmail(), request);
        String mail = created.user().getEmail();
        return obj("userId", created.user().getId(), "name", created.user().displayNameOrEmail(), "existing", false, "batchId", batchId,
                "signInWith", created.profile().getPhone() != null ? created.profile().getPhone() : mail,
                "alsoSignInWith", created.profile().getPhone() != null && !mail.endsWith(".invalid") ? mail : null,
                "oneTimePassword", created.oneTimePassword(),
                "mustChangePassword", Boolean.TRUE.equals(created.profile().getMustChangePassword()));
    }

    // ------------------------------------------------------------------ practice done by a course's students

    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.service.PracticeService practice;

    /** Points and problems solved in the practice area, for the students of one course. */
    @GetMapping("/practice")
    public List<Map<String, Object>> practiceOf(@RequestParam String courseId, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, courseId);
        Set<String> batchScope = access.batchScope(auth, courseId);
        List<String> ids = enrolments.findByCourseId(courseId).stream()
                .filter(e -> !"REVOKED".equals(e.getStatus()))
                .filter(e -> batchScope == null || (e.getBatchId() != null && batchScope.contains(e.getBatchId())))
                .map(Enrolment::getUserId).distinct().toList();
        return practice.forStudents(ids);
    }

    // ------------------------------------------------------------------ attempts to look at

    /**
     * Attempts that ended automatically because the student kept leaving the test, and attempts
     * flagged for the same reason while still running or after: newest first, last 60 days.
     */
    @GetMapping("/attention")
    public List<Map<String, Object>> attention(Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_VIEW);
        Set<String> scope = access.courseScope(auth);
        java.time.Instant since = access.clock().instant().minus(java.time.Duration.ofDays(60));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Attempt a : attempts.findByFlaggedForReviewTrueOrFinalizedBy("POLICY")) {
            if (Boolean.TRUE.equals(a.getVoided()) || a.getStartedAt() == null || a.getStartedAt().isBefore(since)) continue;
            Assessment t = tests.findById(a.getTestId()).orElse(null);
            if (t == null || (scope != null && !scope.contains(t.getCourseId()))) continue;
            Set<String> batchScope = access.batchScope(auth, t.getCourseId());
            if (batchScope != null && (a.getBatchId() == null || !batchScope.contains(a.getBatchId()))) continue;
            boolean ended = "POLICY".equals(a.getFinalizedBy());
            out.add(obj("attemptId", a.getId(), "testId", t.getId(), "test", t.getTitle(),
                    "student", users.findById(a.getUserId()).map(User::displayNameOrEmail).orElse("Student"),
                    "strikes", a.getStrikes(), "endedAutomatically", ended, "inProgress", a.isInProgress(),
                    "at", ended ? a.getSubmittedAt() : a.getStartedAt(),
                    "score", a.getScore(), "maxScore", a.getMaxScore(), "status", a.getStatus()));
        }
        out.sort(java.util.Comparator.comparing((Map<String, Object> m) -> (java.time.Instant) m.get("at"),
                java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
        return out;
    }

    // ------------------------------------------------------------------ review requests

    @GetMapping("/reviews")
    public List<Map<String, Object>> reviewRequests(@RequestParam(defaultValue = "OPEN") String status, Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_GRADE);
        Set<String> scope = access.courseScope(auth);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ReviewRequest r : reviews.findByStatusOrderByCreatedAtAsc(status)) {
            if (scope != null && !scope.contains(r.getCourseId())) continue;
            Attempt a = attempts.findById(r.getAttemptId()).orElse(null);
            Assessment t = tests.findById(r.getTestId()).orElse(null);
            if (a == null || t == null) continue;
            String question = null;
            if (r.getQuestionId() != null) {
                question = attemptService.frozenOf(a).allQuestions().stream().filter(q -> q.id().equals(r.getQuestionId()))
                        .map(q -> q.title() != null && !q.title().isBlank() ? q.title() : shorten(q.body())).findFirst().orElse(null);
            }
            out.add(obj("id", r.getId(), "attemptId", r.getAttemptId(), "testId", t.getId(), "test", t.getTitle(),
                    "student", users.findById(r.getUserId()).map(User::displayNameOrEmail).orElse("Student"),
                    "questionId", r.getQuestionId(), "question", question, "message", r.getMessage(), "status", r.getStatus(),
                    "reply", r.getReply(), "createdAt", r.getCreatedAt(), "handledAt", r.getHandledAt()));
        }
        return out;
    }

    private static String shorten(Paper.Body body) {
        String p = body == null || body.prompt() == null ? "" : body.prompt().strip();
        return p.length() > 80 ? p.substring(0, 80) + "…" : p;
    }

    public record ResolveRequest(Boolean accepted, String reply) {}

    /**
     * Closes a request with a reply the student will read. Changing a mark is a separate, audited
     * step on the attempt itself, so this never moves a score by a side door.
     */
    @PostMapping("/reviews/{id}/resolve")
    @Transactional
    public Map<String, Object> resolve(@PathVariable String id, @RequestBody ResolveRequest body, Authentication auth, HttpServletRequest request) {
        ReviewRequest r = reviews.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That request no longer exists."));
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_GRADE, r.getCourseId());
        if (body.reply() == null || body.reply().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Write a reply for the student.");
        if (!"OPEN".equals(r.getStatus())) throw new ResponseStatusException(HttpStatus.CONFLICT, "This request has already been answered.");
        boolean accepted = Boolean.TRUE.equals(body.accepted());
        r.setStatus(accepted ? "ACCEPTED" : "DECLINED");
        r.setReply(body.reply().strip());
        r.setHandledById(actor.getId());
        r.setHandledAt(access.clock().instant());
        reviews.save(r);
        audit.record(actor, "PORTAL_REVIEW_" + r.getStatus(), "ATTEMPT", r.getAttemptId(), r.getReply(), request);
        String title = tests.findById(r.getTestId()).map(Assessment::getTitle).orElse("your test");
        AttemptService.afterCommit(() -> notifier.reviewReply(r.getUserId(), r.getId(), r.getAttemptId(), title, accepted));
        return obj("id", r.getId(), "status", r.getStatus());
    }

    // ------------------------------------------------------------------ approved adjustments

    /** A member of staff with a course scope may only reach students in the courses they teach. */
    private User studentInScope(Authentication auth, String userId) {
        User student = accounts.requireStudentUser(userId);
        Set<String> scope = access.courseScope(auth);
        if (scope != null && enrolments.findByUserId(userId).stream().map(Enrolment::getCourseId).noneMatch(scope::contains)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This student is not in a course you teach.");
        }
        return student;
    }

    private Map<String, Object> view(String userId) {
        Accommodation a = accommodations.findByUserId(userId).stream().filter(x -> x.getCourseId() == null).findFirst().orElse(null);
        return obj("userId", userId, "extraTimePercent", a == null ? 0 : a.getExtraTimePercent(),
                "allowClipboard", a != null && Boolean.TRUE.equals(a.getAllowClipboard()), "note", a == null ? null : a.getNote());
    }

    @GetMapping("/students/{userId}/accommodation")
    public Map<String, Object> accommodation(@PathVariable String userId, Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_VIEW);
        studentInScope(auth, userId);
        return view(userId);
    }

    public record AccommodationRequest(Integer extraTimePercent, Boolean allowClipboard, String note) {}

    /** Applies to tests the student starts from now on. A test already under way is extended from the monitor instead. */
    @PutMapping("/students/{userId}/accommodation")
    @Transactional
    public Map<String, Object> setAccommodation(@PathVariable String userId, @RequestBody AccommodationRequest body,
                                                Authentication auth, HttpServletRequest request) {
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_MANAGE);
        studentInScope(auth, userId);
        int percent = body.extraTimePercent() == null ? 0 : body.extraTimePercent();
        if (percent < 0 || percent > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Extra time is between 0 and 100 percent.");
        boolean clipboard = Boolean.TRUE.equals(body.allowClipboard());
        Accommodation a = accommodations.findByUserId(userId).stream().filter(x -> x.getCourseId() == null).findFirst().orElse(null);
        if (percent == 0 && !clipboard) {
            if (a != null) accommodations.delete(a);
        } else {
            if (a == null) a = Accommodation.builder().id(UUID.randomUUID().toString()).userId(userId).build();
            a.setExtraTimePercent(percent);
            a.setAllowClipboard(clipboard);
            a.setNote(body.note() == null || body.note().isBlank() ? null : body.note().strip());
            a.setCreatedById(actor.getId());
            a.setCreatedAt(access.clock().instant());
            accommodations.save(a);
        }
        audit.record(actor, "PORTAL_ACCOMMODATION_SET", "USER", userId,
                "Extra time " + percent + "%, clipboard " + (clipboard ? "allowed" : "as the test says"), request);
        return view(userId);
    }
}
