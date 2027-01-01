package com.devanshedutech.portal.web;

import com.devanshedutech.model.Batch;
import com.devanshedutech.model.Course;
import com.devanshedutech.model.Lead;
import com.devanshedutech.model.Permission;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.model.crm.Stage;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Exemption;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.model.Question;
import com.devanshedutech.portal.model.StaffScope;
import com.devanshedutech.portal.model.StudentProfile;
import com.devanshedutech.portal.model.TestSeries;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.EnrolmentRepository;
import com.devanshedutech.portal.repo.ExemptionRepository;
import com.devanshedutech.portal.repo.IntegrityEventRepository;
import com.devanshedutech.portal.repo.QuestionRepository;
import com.devanshedutech.portal.repo.QuestionVersionRepository;
import com.devanshedutech.portal.repo.ScoreChangeRepository;
import com.devanshedutech.portal.repo.StaffScopeRepository;
import com.devanshedutech.portal.repo.StudentProfileRepository;
import com.devanshedutech.portal.repo.TestSeriesRepository;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.JobWorker;
import com.devanshedutech.portal.service.Json;
import com.devanshedutech.portal.service.Leaderboards;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.Scoring;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.TestBuilder;
import com.devanshedutech.portal.service.TestOperations;
import com.devanshedutech.repository.BatchRepository;
import com.devanshedutech.repository.CourseRepository;
import com.devanshedutech.repository.LeadRepository;
import com.devanshedutech.repository.UserRepository;
import com.devanshedutech.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The staff side: student logins, the question bank, building and running tests, marking.
 *
 * <p>Each method works out which course its target belongs to and asks {@link PortalAccess}
 * whether this member of staff may act there. An instructor assigned to one course gets the
 * same "not assigned" answer for another course's test as for one that does not exist.</p>
 */
@RestController
@RequestMapping("/api/portal/admin")
@PreAuthorize("hasAuthority('PERM_ASSESSMENT_VIEW')")
public class StaffController {

    private final PortalAccess access;
    private final TestBuilder builder;
    private final TestOperations operations;
    private final AttemptService attemptService;
    private final Leaderboards leaderboards;
    private final StudentAccounts accounts;
    private final AuditService audit;
    private final CourseRepository courses;
    private final BatchRepository batches;
    private final LeadRepository leads;
    private final UserRepository users;
    private final StudentProfileRepository profiles;
    private final EnrolmentRepository enrolments;
    private final StaffScopeRepository scopes;
    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final TestSeriesRepository seriesRepo;
    private final AssessmentRepository tests;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final IntegrityEventRepository events;
    private final ExemptionRepository exemptions;
    private final ScoreChangeRepository changes;
    @org.springframework.beans.factory.annotation.Autowired private Runner runner;
    @org.springframework.beans.factory.annotation.Autowired private JobWorker jobWorker;

    public StaffController(PortalAccess access, TestBuilder builder, TestOperations operations,
                           AttemptService attemptService, Leaderboards leaderboards, StudentAccounts accounts,
                           AuditService audit, CourseRepository courses, BatchRepository batches, LeadRepository leads,
                           UserRepository users, StudentProfileRepository profiles, EnrolmentRepository enrolments,
                           StaffScopeRepository scopes, QuestionRepository questions, QuestionVersionRepository versions,
                           TestSeriesRepository seriesRepo, AssessmentRepository tests, AttemptRepository attempts,
                           AttemptAnswerRepository answers, IntegrityEventRepository events,
                           ExemptionRepository exemptions, ScoreChangeRepository changes) {
        this.access = access;
        this.builder = builder;
        this.operations = operations;
        this.attemptService = attemptService;
        this.leaderboards = leaderboards;
        this.accounts = accounts;
        this.audit = audit;
        this.courses = courses;
        this.batches = batches;
        this.leads = leads;
        this.users = users;
        this.profiles = profiles;
        this.enrolments = enrolments;
        this.scopes = scopes;
        this.questions = questions;
        this.versions = versions;
        this.seriesRepo = seriesRepo;
        this.tests = tests;
        this.attempts = attempts;
        this.answers = answers;
        this.events = events;
        this.exemptions = exemptions;
        this.changes = changes;
    }

    private static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }

    private static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, what);
    }

    private Assessment testFor(Authentication auth, Permission permission, String testId) {
        Assessment t = tests.findById(testId).orElseThrow(() -> notFound("That test no longer exists."));
        access.requireCourse(auth, permission, t.getCourseId());
        return t;
    }

    private Attempt attemptFor(Authentication auth, Permission permission, String attemptId) {
        Attempt a = attempts.findById(attemptId).orElseThrow(() -> notFound("That attempt does not exist."));
        testFor(auth, permission, a.getTestId());
        return a;
    }

    private void log(User actor, String action, String type, String id, String detail, HttpServletRequest request) {
        audit.record(actor, "PORTAL_" + action, type, id, detail, request);
    }

    // ------------------------------------------------------------------ overview

    /** The courses and batches this member of staff works with, and what they may do. */
    @GetMapping("/overview")
    public Map<String, Object> overview(Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_VIEW);
        Set<String> scope = access.courseScope(auth);
        List<Batch> allBatches = batches.findAllByOrderByStartDateAsc();
        List<Map<String, Object>> out = courses.findAll().stream()
                .filter(c -> scope == null || scope.contains(c.getId()))
                .sorted(Comparator.comparing(Course::getName, String.CASE_INSENSITIVE_ORDER))
                .map(c -> obj("id", c.getId(), "name", c.getName(), "slug", c.getSlug(),
                        "batches", allBatches.stream().filter(b -> c.getId().equals(b.getCourseId()))
                                .map(b -> obj("id", b.getId(), "name", b.getName(), "startDate", b.getStartDate())).toList(),
                        "students", enrolments.findByCourseId(c.getId()).stream().filter(e -> !"REVOKED".equals(e.getStatus())).count(),
                        "series", seriesRepo.findByCourseIdOrderByCreatedAtAsc(c.getId()).size()))
                .toList();
        long marking = answers.findByGrading(Scoring.NEEDS_REVIEW).stream().map(AttemptAnswer::getAttemptId).distinct()
                .map(id -> attempts.findById(id).orElse(null))
                .filter(a -> a != null && !a.isInProgress() && !Boolean.TRUE.equals(a.getVoided()))
                .map(a -> tests.findById(a.getTestId()).orElse(null))
                .filter(t -> t != null && (scope == null || scope.contains(t.getCourseId()))).count();
        return obj("courses", out,
                "canManage", accessCan(auth, Permission.ASSESSMENT_MANAGE),
                "canGrade", accessCan(auth, Permission.ASSESSMENT_GRADE),
                "canManageStudents", accessCan(auth, Permission.ASSESSMENT_MANAGE),
                "canAssignStaff", accessCan(auth, Permission.USER_MANAGE),
                "awaitingMarking", marking,
                "runner", runnerView(),
                "serverNow", access.clock().instant());
    }

    private Map<String, Object> runnerView() {
        Runner.Health h = runner.health();
        return obj("available", h.configured() && h.reachable(), "configured", h.configured(), "languages", h.languages(),
                "sql", h.sql(), "ds", h.ds(), "problems", h.problems(), "queue", jobWorker.queueState());
    }

    /** Whether labs can run, and how deep the grading queue is. */
    @GetMapping("/runner")
    public Map<String, Object> runnerStatus(Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_VIEW);
        return runnerView();
    }

    /** Runs a lab question's reference solution against its own tests. */
    @PostMapping("/questions/{id}/verify")
    public Map<String, Object> verifyQuestion(@PathVariable String id, Authentication auth) {
        Question existing = builder.requireQuestion(id);
        access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, existing.getCourseId());
        return questionView(builder.verify(id));
    }

    /** Sends answers that reached a person only because the runner was down back to be graded. */
    @PostMapping("/attempts/{id}/regrade-labs")
    public Map<String, Object> regradeLabs(@PathVariable String id, Authentication auth) {
        attemptFor(auth, Permission.ASSESSMENT_GRADE, id);
        return obj("attemptId", id, "requeued", jobWorker.requeue(id));
    }

    /**
     * Marks every program, query and notebook of a test again, for all students who have
     * finished it. For use after the checker has been corrected; hand-given marks are kept.
     */
    @PostMapping("/tests/{id}/remark-labs")
    public Map<String, Object> remarkLabs(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_GRADE, id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_GRADE, t.getCourseId());
        int students = 0, answersQueued = 0;
        for (Attempt a : attempts.findByTestId(id)) {
            int n = jobWorker.remark(a.getId());
            if (n > 0) students++;
            answersQueued += n;
        }
        log(actor, "LABS_REMARKED", "ASSESSMENT", id, answersQueued + " answer(s) of " + students + " student(s) queued to be marked again", request);
        return obj("students", students, "answers", answersQueued);
    }

    private boolean accessCan(Authentication auth, Permission p) {
        try {
            access.requireStaff(auth, p);
            return true;
        } catch (ResponseStatusException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ students

    public record NewStudent(String leadId, String email, String courseId, String batchId, String accessType, LocalDate expiresOn) {}
    public record EnrolRequest(String courseId, String batchId, String accessType, String status, LocalDate expiresOn) {}

    /** Enrolled leads with no login yet, for the "give portal access" list. */
    @GetMapping("/students/candidates")
    public List<Map<String, Object>> candidates(Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_MANAGE);
        Set<String> scope = access.courseScope(auth);
        Set<String> have = profiles.findAll().stream().map(StudentProfile::getLeadId).collect(Collectors.toSet());
        return leads.findByStage(Stage.ENROLLED).stream()
                .filter(l -> !have.contains(l.getId()))
                .filter(l -> scope == null || (l.getCourseId() != null && scope.contains(l.getCourseId())))
                .sorted(Comparator.comparing(l -> l.getFullName() == null ? "" : l.getFullName().toLowerCase(Locale.ROOT)))
                .map(l -> obj("leadId", l.getId(), "name", l.getFullName(), "mobile", l.getMobileNumber(),
                        "email", l.getEmail(), "courseId", l.getCourseId(), "course", l.getCourseInterested(),
                        "batchId", l.getBatchId()))
                .toList();
    }

    @GetMapping("/students")
    public List<Map<String, Object>> students(@RequestParam(required = false) String courseId, Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_VIEW);
        Set<String> scope = access.courseScope(auth);
        Map<String, Course> courseById = courses.findAll().stream().collect(Collectors.toMap(Course::getId, c -> c));
        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        Map<String, List<Enrolment>> byUser = enrolments.findAll().stream().collect(Collectors.groupingBy(Enrolment::getUserId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudentProfile p : profiles.findAll()) {
            User u = users.findById(p.getUserId()).orElse(null);
            if (u == null) continue;
            List<Enrolment> mine = byUser.getOrDefault(u.getId(), List.of());
            if (courseId != null && !courseId.isBlank() && mine.stream().noneMatch(e -> e.getCourseId().equals(courseId))) continue;
            // An instructor sees a student only through a course they teach.
            if (scope != null && mine.stream().noneMatch(e -> scope.contains(e.getCourseId()))) continue;
            out.add(obj("userId", u.getId(), "name", u.displayNameOrEmail(), "mobile", p.getPhone(),
                    "email", u.getEmail().endsWith(".invalid") ? null : u.getEmail(), "alias", p.getAlias(),
                    "active", u.isActive(), "lastLoginAt", u.getLastLoginAt(),
                    "mustChangePassword", Boolean.TRUE.equals(p.getMustChangePassword()),
                    "enrolments", mine.stream().filter(e -> scope == null || scope.contains(e.getCourseId())).map(e -> obj(
                            "courseId", e.getCourseId(),
                            "course", courseById.containsKey(e.getCourseId()) ? courseById.get(e.getCourseId()).getName() : "Removed course",
                            "batchId", e.getBatchId(),
                            "batch", e.getBatchId() != null && batchById.containsKey(e.getBatchId()) ? batchById.get(e.getBatchId()).getName() : null,
                            "status", e.isExpired(access.today()) ? "EXPIRED" : e.getStatus(),
                            "accessType", e.getAccessType(), "expiresOn", e.getExpiresOn())).toList()));
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("name")).toLowerCase(Locale.ROOT)));
        return out;
    }

    /** Creates the login and shows its one-time password exactly once. */
    @PostMapping("/students")
    @Transactional
    public Map<String, Object> createStudent(@RequestBody NewStudent body, Authentication auth, HttpServletRequest request) {
        Lead lead = leads.findById(body.leadId() == null ? "" : body.leadId()).orElseThrow(() -> notFound("That student is not in the CRM."));
        String courseId = body.courseId() == null || body.courseId().isBlank() ? lead.getCourseId() : body.courseId();
        if (courseId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the course this student is enrolled in.");
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, courseId);
        StudentAccounts.Created created = accounts.createFromLead(lead.getId(), body.email(), actor.getId());
        String batchId = body.batchId() == null || body.batchId().isBlank() ? lead.getBatchId() : body.batchId();
        accounts.enrol(created.user().getId(), courseId, batchId, body.accessType(), "ACTIVE", body.expiresOn(), actor.getId());
        log(actor, "STUDENT_CREATED", "USER", created.user().getId(), "Portal login for " + created.user().displayNameOrEmail(), request);
        return obj("userId", created.user().getId(), "name", created.user().displayNameOrEmail(),
                "mobile", created.profile().getPhone(), "oneTimePassword", created.oneTimePassword());
    }

    @PostMapping("/students/{userId}/password")
    public Map<String, Object> resetStudentPassword(@PathVariable String userId, Authentication auth, HttpServletRequest request) {
        User actor = requireStudentInScope(auth, userId);
        String password = accounts.resetPassword(userId);
        log(actor, "STUDENT_PASSWORD_RESET", "USER", userId, "One-time password issued", request);
        return obj("userId", userId, "oneTimePassword", password);
    }

    @PutMapping("/students/{userId}/enrolments")
    public Map<String, Object> enrol(@PathVariable String userId, @RequestBody EnrolRequest body, Authentication auth,
                                     HttpServletRequest request) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        Enrolment e = accounts.enrol(userId, body.courseId(), body.batchId(), body.accessType(), body.status(), body.expiresOn(), actor.getId());
        log(actor, "ENROLMENT_SAVED", "USER", userId, e.getStatus() + " " + e.getAccessType() + " in course " + e.getCourseId(), request);
        return obj("id", e.getId(), "courseId", e.getCourseId(), "batchId", e.getBatchId(), "status", e.getStatus(),
                "accessType", e.getAccessType(), "expiresOn", e.getExpiresOn());
    }

    private User requireStudentInScope(Authentication auth, String userId) {
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_MANAGE);
        accounts.requireStudentUser(userId);
        Set<String> scope = access.courseScope(auth);
        if (scope != null && enrolments.findByUserId(userId).stream().noneMatch(e -> scope.contains(e.getCourseId()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This student is not in a course assigned to you.");
        }
        return actor;
    }

    // ------------------------------------------------------------------ instructor assignments

    public record ScopeRequest(List<ScopeItem> courses) {}
    public record ScopeItem(String courseId, String batchId) {}

    @GetMapping("/staff")
    public List<Map<String, Object>> staff(Authentication auth) {
        access.requireStaff(auth, Permission.USER_MANAGE);
        return users.findAllByOrderByDisplayNameAsc().stream()
                .filter(u -> u.role() == Role.INSTRUCTOR || u.role() == Role.REVIEWER)
                .map(u -> obj("userId", u.getId(), "name", u.displayNameOrEmail(), "role", u.role().getLabel(),
                        "courses", scopes.findByUserId(u.getId()).stream()
                                .map(s -> obj("courseId", s.getCourseId(), "batchId", s.getBatchId())).toList()))
                .toList();
    }

    @PutMapping("/staff/{userId}/scope")
    @Transactional
    public Map<String, Object> setScope(@PathVariable String userId, @RequestBody ScopeRequest body, Authentication auth,
                                        HttpServletRequest request) {
        User actor = access.requireStaff(auth, Permission.USER_MANAGE);
        User target = users.findById(userId).orElseThrow(() -> notFound("That member of staff does not exist."));
        if (target.role() != Role.INSTRUCTOR && target.role() != Role.REVIEWER) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only instructors and reviewers are assigned to courses.");
        }
        scopes.deleteByUserId(userId);
        List<ScopeItem> items = body.courses() == null ? List.of() : body.courses();
        for (ScopeItem item : items) {
            if (courses.findById(item.courseId() == null ? "" : item.courseId()).isEmpty()) continue;
            scopes.save(StaffScope.builder().id(UUID.randomUUID().toString()).userId(userId).courseId(item.courseId())
                    .batchId(item.batchId() == null || item.batchId().isBlank() ? null : item.batchId()).build());
        }
        log(actor, "STAFF_SCOPE_SET", "USER", userId, items.size() + " course assignment(s)", request);
        return obj("userId", userId, "courses", items);
    }

    // ------------------------------------------------------------------ question bank

    private Map<String, Object> questionView(Question q) {
        return obj("id", q.getId(), "courseId", q.getCourseId(), "type", q.getType(), "title", q.getTitle(),
                "module", q.getModule(), "topic", q.getTopic(), "tags", q.getTags(), "difficulty", q.getDifficulty(),
                "status", q.getStatus(), "version", q.getVersion(), "defaultMarks", q.getDefaultMarks(),
                "body", Json.read(q.getBody(), Paper.Body.class), "key", Json.read(q.getAnswerKey(), Paper.Key.class),
                "lab", Kinds.LAB_TYPES.contains(q.getType()),
                "verified", !Kinds.LAB_TYPES.contains(q.getType()) || java.util.Objects.equals(q.getVerifiedVersion(), q.getVersion()),
                "verifyNote", q.getVerifyNote(),
                "updatedAt", q.getUpdatedAt());
    }

    @GetMapping("/questions")
    public List<Map<String, Object>> questions(@RequestParam String courseId, @RequestParam(required = false) String q,
                                               @RequestParam(required = false) String type,
                                               @RequestParam(required = false) String status, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, courseId);
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        return questions.findByCourseIdOrderByUpdatedAtDesc(courseId).stream()
                .filter(x -> type == null || type.isBlank() || type.equalsIgnoreCase(x.getType()))
                .filter(x -> status == null || status.isBlank() ? !"ARCHIVED".equals(x.getStatus()) : status.equalsIgnoreCase(x.getStatus()))
                .filter(x -> needle.isEmpty() || String.join(" ", String.valueOf(x.getTitle()), String.valueOf(x.getTopic()),
                        String.valueOf(x.getTags()), String.valueOf(x.getModule()), x.getBody()).toLowerCase(Locale.ROOT).contains(needle))
                .map(this::questionView).toList();
    }

    @PostMapping("/questions")
    public Map<String, Object> createQuestion(@RequestBody TestBuilder.QuestionInput body, Authentication auth) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        return questionView(checked(builder.saveQuestion(null, body, actor.getId())));
    }

    /** A lab question is checked in the runner as soon as it is saved, outside the save itself. */
    private Question checked(Question q) {
        return Kinds.LAB_TYPES.contains(q.getType()) && !"DRAFT".equals(q.getStatus()) ? builder.verify(q.getId()) : q;
    }

    @PutMapping("/questions/{id}")
    public Map<String, Object> updateQuestion(@PathVariable String id, @RequestBody TestBuilder.QuestionInput body, Authentication auth) {
        Question existing = builder.requireQuestion(id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, existing.getCourseId());
        return questionView(checked(builder.saveQuestion(id, body, actor.getId())));
    }

    @PostMapping("/questions/{id}/duplicate")
    public Map<String, Object> duplicateQuestion(@PathVariable String id, Authentication auth) {
        Question existing = builder.requireQuestion(id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, existing.getCourseId());
        return questionView(builder.duplicateQuestion(id, actor.getId()));
    }

    @GetMapping("/questions/{id}/versions")
    public List<Map<String, Object>> questionVersions(@PathVariable String id, Authentication auth) {
        Question existing = builder.requireQuestion(id);
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, existing.getCourseId());
        return versions.findByQuestionIdOrderByVersionDesc(id).stream().map(v -> obj("version", v.getVersion(),
                "savedAt", v.getSavedAt(), "body", Json.read(v.getBody(), Paper.Body.class),
                "key", Json.read(v.getAnswerKey(), Paper.Key.class))).toList();
    }

    // ------------------------------------------------------------------ datasets

    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.service.Datasets datasets;
    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.repo.DatasetRepository datasetRepo;

    private Map<String, Object> datasetView(com.devanshedutech.portal.model.Dataset d) {
        return obj("id", d.getId(), "courseId", d.getCourseId(), "name", d.getName(), "version", d.getVersion(),
                "description", d.getDescription(), "task", d.getTask(), "target", d.getTargetColumn(), "idColumn", d.getIdColumn(),
                "dictionary", Json.read(d.getDictionary(), List.class), "stats", Json.read(d.getStats(), Map.class),
                "testRows", datasets.labelsOf(d).size(), "createdAt", d.getCreatedAt());
    }

    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.service.ProjectMaker projectMaker;

    /** Each dataset comes with the tests that use it, so the list can say whether students have it yet. */
    @GetMapping("/datasets")
    public List<Map<String, Object>> datasets(@RequestParam String courseId, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, courseId);
        var uses = projectMaker.uses(courseId);
        return datasetRepo.findByCourseIdOrderByNameAscVersionDesc(courseId).stream().map(d -> {
            Map<String, Object> view = datasetView(d);
            view.put("projects", uses.getOrDefault(d.getId(), List.of()));
            return view;
        }).toList();
    }

    /** One step from a dataset to a project students can open: the question and the test are written here. */
    @PostMapping("/datasets/{id}/project")
    public com.devanshedutech.portal.service.ProjectMaker.Made datasetProject(@PathVariable String id,
            @RequestBody(required = false) com.devanshedutech.portal.service.ProjectMaker.Input body, Authentication auth, HttpServletRequest request) {
        var d = datasets.require(id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, d.getCourseId());
        var made = projectMaker.make(id, body == null ? new com.devanshedutech.portal.service.ProjectMaker.Input(null, null, null, null) : body, actor.getId());
        log(actor, "DATASET_PROJECT_MADE", "ASSESSMENT", made.testId(), made.title(), request);
        return made;
    }

    /** Uploads a table and splits it, with a fixed seed, into what students see and the answers they do not. */
    @PostMapping("/datasets")
    public Map<String, Object> createDataset(@RequestBody com.devanshedutech.portal.service.Datasets.Input body, Authentication auth,
                                             HttpServletRequest request) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        var d = datasets.create(body, actor.getId());
        log(actor, "DATASET_CREATED", "DATASET", d.getId(), d.getName() + " v" + d.getVersion(), request);
        return datasetView(d);
    }

    @GetMapping("/datasets/{id}/rows")
    public com.devanshedutech.portal.service.Datasets.Page datasetRows(@PathVariable String id, @RequestParam(defaultValue = "train") String part,
                                                                      @RequestParam(defaultValue = "0") int page, Authentication auth) {
        var d = datasets.require(id);
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, d.getCourseId());
        return datasets.rows(d, part, page, 25, null, false, null, null, null);
    }

    // ------------------------------------------------------------------ series and tests

    private Map<String, Object> seriesView(TestSeries s) {
        return obj("id", s.getId(), "courseId", s.getCourseId(), "batchId", s.getBatchId(), "title", s.getTitle(),
                "description", s.getDescription(), "module", s.getModule(), "topic", s.getTopic(),
                "difficulty", s.getDifficulty(), "status", s.getStatus());
    }

    private Map<String, Object> testView(Assessment t, boolean withProblems) {
        Instant now = access.clock().instant();
        List<Attempt> all = attempts.findByTestId(t.getId());
        Map<String, Object> out = obj("id", t.getId(), "seriesId", t.getSeriesId(), "courseId", t.getCourseId(),
                "title", t.getTitle(), "kind", t.getKind(), "policy", t.getPolicy(), "status", t.getStatus(),
                "closed", t.isClosed(now), "opensAt", t.getOpensAt(), "closesAt", t.getClosesAt(),
                "durationSeconds", t.getDurationSeconds(), "maxAttempts", t.getMaxAttempts(),
                "releaseAt", t.getReleaseAt(), "resultsReleasedAt", t.getResultsReleasedAt(),
                "weight", t.getWeight(), "required", t.getRequired(), "freeAccess", t.getFreeAccess(),
                "version", t.getVersion(), "config", builder.configOf(t),
                "attempts", all.size(),
                "inProgress", all.stream().filter(Attempt::isInProgress).count(),
                "awaitingReview", all.stream().filter(a -> Kinds.AWAITING_REVIEW.equals(a.getStatus())).count(),
                "locked", !all.isEmpty());
        if (withProblems) out.put("problems", builder.validate(t, now));
        return out;
    }

    @GetMapping("/series")
    public List<Map<String, Object>> series(@RequestParam String courseId, Authentication auth) {
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, courseId);
        return seriesRepo.findByCourseIdOrderByCreatedAtAsc(courseId).stream().map(s -> {
            Map<String, Object> view = seriesView(s);
            view.put("tests", tests.findBySeriesIdOrderByOpensAtAscCreatedAtAsc(s.getId()).stream()
                    .map(t -> testView(t, false)).toList());
            return view;
        }).toList();
    }

    @PostMapping("/series")
    public Map<String, Object> createSeries(@RequestBody TestBuilder.SeriesInput body, Authentication auth) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, body.courseId() == null ? "" : body.courseId());
        return seriesView(builder.saveSeries(null, body, actor.getId()));
    }

    @PutMapping("/series/{id}")
    public Map<String, Object> updateSeries(@PathVariable String id, @RequestBody TestBuilder.SeriesInput body, Authentication auth) {
        TestSeries existing = builder.requireSeries(id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, existing.getCourseId());
        return seriesView(builder.saveSeries(id, body, actor.getId()));
    }

    @GetMapping("/tests/{id}")
    public Map<String, Object> test(@PathVariable String id, Authentication auth) {
        return testView(testFor(auth, Permission.ASSESSMENT_VIEW, id), true);
    }

    @PostMapping("/tests")
    public Map<String, Object> createTest(@RequestBody TestBuilder.TestInput body, Authentication auth) {
        TestSeries series = builder.requireSeries(body.seriesId() == null ? "" : body.seriesId());
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, series.getCourseId());
        return testView(builder.saveTest(null, body, actor.getId()), true);
    }

    @PutMapping("/tests/{id}")
    public Map<String, Object> updateTest(@PathVariable String id, @RequestBody TestBuilder.TestInput body, Authentication auth) {
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_MANAGE, testFor(auth, Permission.ASSESSMENT_MANAGE, id).getCourseId());
        return testView(builder.saveTest(id, body, actor.getId()), true);
    }

    @PostMapping("/tests/{id}/publish")
    public Map<String, Object> publish(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "TEST_PUBLISHED", "TEST", id, t.getTitle(), request);
        return testView(builder.publish(id), true);
    }

    @PostMapping("/tests/{id}/unpublish")
    public Map<String, Object> unpublish(@PathVariable String id, Authentication auth) {
        testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        return testView(builder.unpublish(id), true);
    }

    @PostMapping("/tests/{id}/close")
    public Map<String, Object> close(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "TEST_CLOSED", "TEST", id, t.getTitle(), request);
        return testView(operations.close(id), true);
    }

    /** How many students have this test, and how many of them have written it: shown before it is opened again. */
    @GetMapping("/tests/{id}/reach")
    public Map<String, Object> reach(@PathVariable String id, Authentication auth) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_VIEW, id);
        String batchId = seriesRepo.findById(t.getSeriesId()).map(TestSeries::getBatchId).orElse(null);
        Set<String> has = enrolments.findByCourseId(t.getCourseId()).stream()
                .filter(e -> "ACTIVE".equals(e.getStatus()) && (batchId == null || batchId.equals(e.getBatchId())))
                .map(Enrolment::getUserId).collect(Collectors.toSet());
        Set<String> wrote = attempts.findByTestId(id).stream().filter(a -> !Boolean.TRUE.equals(a.getVoided()))
                .map(Attempt::getUserId).collect(Collectors.toSet());
        long wroteAndHas = wrote.stream().filter(has::contains).count();
        return obj("students", has.size(), "wrote", wroteAndHas, "notYet", has.size() - wroteAndHas,
                "batch", batchId == null ? null : batches.findById(batchId).map(Batch::getName).orElse(null));
    }

    public record ReopenRequest(Instant closesAt, Boolean everyone) {}

    /** Opens a closed test again, for the students who missed it or for everyone. */
    @PostMapping("/tests/{id}/reopen")
    public Map<String, Object> reopen(@PathVariable String id, @RequestBody ReopenRequest body, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        boolean everyone = Boolean.TRUE.equals(body.everyone());
        Assessment opened = operations.reopen(id, body.closesAt(), everyone);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "TEST_OPENED_AGAIN", "TEST", id, t.getTitle()
                + (opened.getClosesAt() == null ? "" : ", until " + opened.getClosesAt())
                + (everyone ? ", one more try for those who wrote it" : ", for those who have not written it"), request);
        return testView(opened, true);
    }

    @PostMapping("/tests/{id}/release")
    public Map<String, Object> release(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        Assessment released = operations.release(id);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "RESULTS_RELEASED", "TEST", id, t.getTitle(), request);
        return testView(released, true);
    }

    @PostMapping("/tests/{id}/unrelease")
    public Map<String, Object> unrelease(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "RESULTS_WITHDRAWN", "TEST", id, t.getTitle(), request);
        return testView(operations.unrelease(id), true);
    }

    /** The paper as a student would get it, built fresh and never stored. No keys. */
    @GetMapping("/tests/{id}/preview")
    public Map<String, Object> preview(@PathVariable String id, Authentication auth) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_VIEW, id);
        Map<String, Paper.Key> discarded = new LinkedHashMap<>();
        Paper.Frozen frozen = attemptService.freezePreview(t, discarded);
        return obj("test", obj("id", t.getId(), "title", t.getTitle(), "policy", t.getPolicy(),
                "durationSeconds", t.getDurationSeconds()), "sections", frozen.sections());
    }

    /**
     * The whole paper with its answers on one page, for the staff who set and mark it: the same
     * keys the question bank already shows them, gathered in the order of the test.
     */
    @GetMapping("/tests/{id}/answer-key")
    public Map<String, Object> answerKey(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_VIEW, id);
        User actor = access.requireCourse(auth, Permission.ASSESSMENT_VIEW, t.getCourseId());
        Paper.Config config = builder.configOf(t);
        List<Map<String, Object>> sections = new ArrayList<>();
        double total = 0;
        int count = 0;
        for (Paper.Section section : config.sectionsOrEmpty()) {
            List<Map<String, Object>> qs = new ArrayList<>();
            double marks = 0;
            for (Paper.Item item : section.items() == null ? List.<Paper.Item>of() : section.items()) {
                Question q = questions.findById(item.questionId() == null ? "" : item.questionId()).orElse(null);
                if (q == null) continue;
                double worth = item.marks() == null ? (q.getDefaultMarks() == null ? 1 : q.getDefaultMarks()) : item.marks();
                marks += worth;
                qs.add(obj("id", q.getId(), "type", q.getType(), "title", q.getTitle(), "marks", worth,
                        "body", Json.read(q.getBody(), Paper.Body.class), "key", Json.read(q.getAnswerKey(), Paper.Key.class)));
            }
            if (section.best() > 0 && !qs.isEmpty()) marks = marks / qs.size() * section.best();
            total += marks;
            count += qs.size();
            sections.add(obj("title", section.title(), "countBest", section.best() == 0 ? null : section.best(), "marks", Scoring.round(marks), "questions", qs));
        }
        log(actor, "ANSWER_KEY_VIEWED", "ASSESSMENT", t.getId(), t.getTitle(), request);
        return obj("test", obj("id", t.getId(), "title", t.getTitle(), "policy", t.getPolicy(), "status", t.getStatus(),
                "durationSeconds", t.getDurationSeconds(), "questions", count, "totalMarks", Scoring.round(total),
                "shuffled", Boolean.TRUE.equals(config.shuffleQuestions()) || Boolean.TRUE.equals(config.shuffleOptions())), "sections", sections);
    }

    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.service.CameraWatch cameraWatch;
    @org.springframework.beans.factory.annotation.Autowired private com.devanshedutech.portal.repo.CameraPhotoRepository cameraPhotos;

    /**
     * One photo from a camera-watched exam, for the staff who may open that attempt. Sent as a
     * picture and nothing else: the bytes came from a student's browser.
     */
    @GetMapping("/camera/{photoId}")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> cameraPhoto(@PathVariable String photoId, Authentication auth) {
        com.devanshedutech.portal.model.CameraPhoto p = cameraWatch.require(photoId);
        attemptFor(auth, Permission.ASSESSMENT_VIEW, p.getAttemptId());
        return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.IMAGE_JPEG)
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header("Cache-Control", "private, no-store")
                .body(new org.springframework.core.io.FileSystemResource(cameraWatch.fileOf(p)));
    }

    // ------------------------------------------------------------------ running a test

    /** Who is sitting it, how far they are, and when the server last heard from them. */
    @GetMapping("/tests/{id}/attempts")
    public List<Map<String, Object>> testAttempts(@PathVariable String id, Authentication auth) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_VIEW, id);
        Set<String> batchScope = access.batchScope(auth, t.getCourseId());
        Map<String, Batch> batchById = batches.findAll().stream().collect(Collectors.toMap(Batch::getId, b -> b));
        List<Attempt> all = attempts.findByTestId(id).stream()
                .filter(a -> batchScope == null || (a.getBatchId() != null && batchScope.contains(a.getBatchId()))).toList();
        Map<String, List<AttemptAnswer>> rows = answers.findByAttemptIdIn(all.stream().map(Attempt::getId).toList()).stream()
                .collect(Collectors.groupingBy(AttemptAnswer::getAttemptId));
        Map<String, User> userById = users.findAllById(all.stream().map(Attempt::getUserId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
        Instant now = access.clock().instant();
        // For a camera-watched test: whether each student's camera came on, and how many moments it counted.
        boolean watchedByCamera = builder.configOf(t).cameraOn();
        Map<String, String> cameraOf = new java.util.HashMap<>();
        Map<String, Long> cameraFlags = new java.util.HashMap<>();
        if (watchedByCamera) {
            List<String> ids = all.stream().map(Attempt::getId).toList();
            for (com.devanshedutech.portal.model.CameraPhoto p : ids.isEmpty() ? List.<com.devanshedutech.portal.model.CameraPhoto>of() : cameraPhotos.findByAttemptIdIn(ids)) {
                cameraOf.put(p.getAttemptId(), "ON");
                if (Boolean.TRUE.equals(p.getCounted())) cameraFlags.merge(p.getAttemptId(), 1L, Long::sum);
            }
            for (Attempt x : all) {
                if (cameraOf.containsKey(x.getId())) continue;
                boolean none = events.findByAttemptIdOrderByServerAtAsc(x.getId()).stream().anyMatch(e -> e.getType().contains("CAMERA_NONE"));
                cameraOf.put(x.getId(), none ? "NONE" : "WAITING");
            }
        }
        return all.stream().sorted(Comparator.comparing(Attempt::getStartedAt).reversed()).map(a -> {
            List<AttemptAnswer> mine = rows.getOrDefault(a.getId(), List.of());
            Instant lastSave = mine.stream().map(AttemptAnswer::getSavedAt).filter(x -> x != null).max(Comparator.naturalOrder()).orElse(null);
            User u = userById.get(a.getUserId());
            return obj("attemptId", a.getId(), "userId", a.getUserId(), "name", u == null ? "Student" : u.displayNameOrEmail(),
                    "batch", a.getBatchId() != null && batchById.containsKey(a.getBatchId()) ? batchById.get(a.getBatchId()).getName() : null,
                    "number", a.getAttemptNumber(), "status", a.getStatus(), "startedAt", a.getStartedAt(),
                    "deadlineAt", a.getDeadlineAt(), "submittedAt", a.getSubmittedAt(), "finalizedBy", a.getFinalizedBy(),
                    "answered", mine.stream().filter(x -> x.getResponse() != null).count(),
                    "questions", attemptService.frozenOf(a).allQuestions().size(),
                    "lastSaveAt", lastSave,
                    "online", a.isInProgress() && a.getLeaseSeenAt() != null && a.getLeaseSeenAt().isAfter(now.minusSeconds(45)),
                    "lastSeenAt", a.getLeaseSeenAt(),
                    "strikes", a.getStrikes(), "flagged", Boolean.TRUE.equals(a.getFlaggedForReview()),
                    "extraSeconds", a.getExtraSeconds(), "voided", Boolean.TRUE.equals(a.getVoided()),
                    "camera", cameraOf.get(a.getId()), "cameraFlags", cameraFlags.getOrDefault(a.getId(), 0L),
                    "score", a.getScore(), "maxScore", a.getMaxScore(), "percent", a.getPercent(), "passed", a.getPassed(),
                    "toMark", mine.stream().filter(x -> Scoring.NEEDS_REVIEW.equals(x.getGrading())).count());
        }).toList();
    }

    @GetMapping("/tests/{id}/leaderboard")
    public Leaderboards.Board testLeaderboard(@PathVariable String id, @RequestParam(required = false) String batchId, Authentication auth) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_VIEW, id);
        return leaderboards.forTest(t, null, batchId == null || batchId.isBlank() ? null : batchId);
    }

    @GetMapping("/series/{id}/leaderboard")
    public Leaderboards.Board seriesLeaderboard(@PathVariable String id, @RequestParam(required = false) String batchId, Authentication auth) {
        TestSeries s = builder.requireSeries(id);
        access.requireCourse(auth, Permission.ASSESSMENT_VIEW, s.getCourseId());
        return leaderboards.forTests(tests.findBySeriesIdOrderByOpensAtAscCreatedAtAsc(id), s.getCourseId(), s.getBatchId(),
                null, batchId == null || batchId.isBlank() ? null : batchId);
    }

    public record ExemptRequest(String userId, String reason) {}

    @PostMapping("/tests/{id}/exemptions")
    public Map<String, Object> exempt(@PathVariable String id, @RequestBody ExemptRequest body, Authentication auth, HttpServletRequest request) {
        Assessment t = testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_MANAGE);
        if (body.reason() == null || body.reason().isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give the reason for the exemption.");
        accounts.requireStudentUser(body.userId());
        Exemption e = exemptions.findByTestIdAndUserId(id, body.userId()).orElseGet(() ->
                Exemption.builder().id(UUID.randomUUID().toString()).testId(id).userId(body.userId()).build());
        e.setReason(body.reason().trim());
        e.setCreatedById(actor.getId());
        e.setCreatedAt(access.clock().instant());
        exemptions.save(e);
        log(actor, "EXEMPTION_GRANTED", "TEST", id, "Student " + body.userId() + ": " + e.getReason(), request);
        return obj("testId", t.getId(), "userId", body.userId(), "reason", e.getReason());
    }

    @DeleteMapping("/tests/{id}/exemptions/{userId}")
    public Map<String, Object> removeExemption(@PathVariable String id, @PathVariable String userId, Authentication auth, HttpServletRequest request) {
        testFor(auth, Permission.ASSESSMENT_MANAGE, id);
        exemptions.findByTestIdAndUserId(id, userId).ifPresent(exemptions::delete);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "EXEMPTION_REMOVED", "TEST", id, "Student " + userId, request);
        return obj("testId", id, "userId", userId);
    }

    public record RegradeRequest(String questionId, Paper.Key key, String reason) {}

    /** Corrects one question's key for everyone who sat the test and re-marks them. */
    @PostMapping("/tests/{id}/regrade")
    public Map<String, Object> regrade(@PathVariable String id, @RequestBody RegradeRequest body, Authentication auth, HttpServletRequest request) {
        testFor(auth, Permission.ASSESSMENT_GRADE, id);
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_GRADE);
        int moved = attemptService.regradeQuestion(id, body.questionId(), body.key(), body.reason(), actor.getId());
        log(actor, "REGRADE", "TEST", id, moved + " score(s) changed. " + body.reason(), request);
        return obj("testId", id, "scoresChanged", moved);
    }

    // ------------------------------------------------------------------ one attempt

    /** Everything about one attempt, keys included. Staff only. */
    @GetMapping("/attempts/{id}")
    public Map<String, Object> attempt(@PathVariable String id, Authentication auth) {
        Attempt a = attemptFor(auth, Permission.ASSESSMENT_VIEW, id);
        Assessment t = tests.findById(a.getTestId()).orElseThrow();
        User u = users.findById(a.getUserId()).orElse(null);
        Map<String, Paper.Key> keys = attemptService.keysOf(a);
        Map<String, AttemptAnswer> rows = answers.findByAttemptId(id).stream()
                .collect(Collectors.toMap(AttemptAnswer::getQuestionId, x -> x, (x, y) -> x));
        List<Map<String, Object>> qs = attemptService.frozenOf(a).allQuestions().stream().map(q -> {
            AttemptAnswer row = rows.get(q.id());
            return obj("id", q.id(), "type", q.type(), "title", q.title(), "topic", q.topic(), "body", q.body(),
                    "marks", q.marks(), "negative", q.negative(), "key", keys.get(q.id()),
                    "response", row == null ? null : Kinds.LAB_TYPES.contains(q.type()) ? AttemptService.counted(row)
                            : Json.read(row.getResponse(), Paper.Response.class),
                    "lab", row == null ? null : Json.read(row.getAutoFeedback(), Map.class),
                    "awarded", row == null ? null : row.getAwarded(), "grading", row == null ? null : row.getGrading(),
                    "feedback", row == null ? null : row.getFeedback(), "savedAt", row == null ? null : row.getSavedAt());
        }).toList();
        return obj("attemptId", a.getId(), "testId", t.getId(), "test", t.getTitle(),
                "student", u == null ? "Student" : u.displayNameOrEmail(), "userId", a.getUserId(),
                "status", a.getStatus(), "startedAt", a.getStartedAt(), "deadlineAt", a.getDeadlineAt(),
                "submittedAt", a.getSubmittedAt(), "finalizedBy", a.getFinalizedBy(), "receiptId", a.getReceiptId(),
                "score", a.getScore(), "maxScore", a.getMaxScore(), "percent", a.getPercent(), "passed", a.getPassed(),
                "strikes", a.getStrikes(), "flagged", Boolean.TRUE.equals(a.getFlaggedForReview()),
                "voided", Boolean.TRUE.equals(a.getVoided()), "extraSeconds", a.getExtraSeconds(),
                "questions", qs,
                // The paper's parts in this student's order, so the page can be laid out part by part.
                "parts", attemptService.frozenOf(a).sections().stream().map(sec -> obj("title", sec.title(),
                        "countBest", sec.best() == 0 ? null : sec.best(),
                        "questionIds", sec.questions().stream().map(Paper.FrozenQuestion::id).toList())).toList(),
                "camera", builder.configOf(t).cameraOn(),
                "photos", cameraWatch.of(id).stream().map(p -> obj("id", p.getId(), "kind", p.getKind(), "counted", Boolean.TRUE.equals(p.getCounted()), "at", p.getTakenAt())).toList(),
                "events", events.findByAttemptIdOrderByServerAtAsc(id).stream().map(e -> obj("type", e.getType(),
                        "category", e.getCategory(), "at", e.getServerAt(), "merged", e.getMerged(),
                        "durationMs", e.getDurationMs(), "detail", e.getDetail())).toList(),
                "history", changes.findByAttemptIdOrderByAtAsc(id).stream().map(c -> obj("at", c.getAt(), "kind", c.getKind(),
                        "questionId", c.getQuestionId(), "oldScore", c.getOldScore(), "newScore", c.getNewScore(),
                        "reason", c.getReason(), "by", c.getById() == null ? null : users.findById(c.getById()).map(User::displayNameOrEmail).orElse(null))).toList());
    }

    public record MarkRequest(String questionId, Double awarded, String feedback, String reason) {}
    public record ReasonRequest(Integer seconds, String reason) {}

    @PostMapping("/attempts/{id}/marks")
    public Map<String, Object> mark(@PathVariable String id, @RequestBody MarkRequest body, Authentication auth, HttpServletRequest request) {
        attemptFor(auth, Permission.ASSESSMENT_GRADE, id);
        User actor = access.requireStaff(auth, Permission.ASSESSMENT_GRADE);
        if (body.awarded() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the marks.");
        Attempt a = attemptService.manualMark(id, body.questionId(), body.awarded(), body.feedback(), actor.getId(), body.reason());
        log(actor, "ANSWER_MARKED", "ATTEMPT", id, "Question " + body.questionId() + " = " + body.awarded(), request);
        return obj("attemptId", id, "status", a.getStatus(), "score", a.getScore(), "maxScore", a.getMaxScore(), "percent", a.getPercent());
    }

    private String requireReason(ReasonRequest body) {
        if (body == null || body.reason() == null || body.reason().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give a reason. It is kept in the audit trail.");
        }
        return body.reason().trim();
    }

    @PostMapping("/attempts/{id}/extend")
    public Map<String, Object> extend(@PathVariable String id, @RequestBody ReasonRequest body, Authentication auth, HttpServletRequest request) {
        attemptFor(auth, Permission.ASSESSMENT_MANAGE, id);
        String reason = requireReason(body);
        Attempt a = attemptService.extend(id, body.seconds() == null ? 0 : body.seconds());
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "TIME_EXTENDED", "ATTEMPT", id, body.seconds() + "s. " + reason, request);
        return obj("attemptId", id, "deadlineAt", a.getDeadlineAt(), "extraSeconds", a.getExtraSeconds());
    }

    @PostMapping("/attempts/{id}/recover")
    public Map<String, Object> recover(@PathVariable String id, @RequestBody ReasonRequest body, Authentication auth, HttpServletRequest request) {
        attemptFor(auth, Permission.ASSESSMENT_MANAGE, id);
        String reason = requireReason(body);
        attemptService.releaseLease(id);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "ATTEMPT_RECOVERED", "ATTEMPT", id, reason, request);
        return obj("attemptId", id);
    }

    @PostMapping("/attempts/{id}/void")
    public Map<String, Object> voidAttempt(@PathVariable String id, @RequestBody ReasonRequest body, Authentication auth, HttpServletRequest request) {
        attemptFor(auth, Permission.ASSESSMENT_MANAGE, id);
        String reason = requireReason(body);
        attemptService.voidAttempt(id);
        log(access.requireStaff(auth, Permission.ASSESSMENT_MANAGE), "ATTEMPT_VOIDED", "ATTEMPT", id, reason, request);
        return obj("attemptId", id, "voided", true);
    }

    /** Answers waiting for a person, oldest first. */
    @GetMapping("/marking")
    public List<Map<String, Object>> marking(Authentication auth) {
        access.requireStaff(auth, Permission.ASSESSMENT_GRADE);
        Set<String> scope = access.courseScope(auth);
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, List<AttemptAnswer>> byAttempt = answers.findByGrading(Scoring.NEEDS_REVIEW).stream()
                .collect(Collectors.groupingBy(AttemptAnswer::getAttemptId));
        for (Map.Entry<String, List<AttemptAnswer>> entry : byAttempt.entrySet()) {
            Attempt a = attempts.findById(entry.getKey()).orElse(null);
            if (a == null || a.isInProgress() || Boolean.TRUE.equals(a.getVoided())) continue;
            Assessment t = tests.findById(a.getTestId()).orElse(null);
            if (t == null || (scope != null && !scope.contains(t.getCourseId()))) continue;
            User u = users.findById(a.getUserId()).orElse(null);
            out.add(obj("attemptId", a.getId(), "testId", t.getId(), "test", t.getTitle(),
                    "student", u == null ? "Student" : u.displayNameOrEmail(),
                    "submittedAt", a.getSubmittedAt(), "toMark", entry.getValue().size()));
        }
        out.sort(Comparator.comparing(m -> (Instant) m.get("submittedAt"), Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }
}
