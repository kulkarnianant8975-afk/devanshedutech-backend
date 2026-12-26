package com.devanshedutech.portal.web;

import com.devanshedutech.controller.RateLimiter;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Enrolment;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.runner.Runner;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.LabService;
import com.devanshedutech.portal.service.Leaderboards;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentViews;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * The student's side of the portal. Every method starts by establishing who is asking, and
 * every attempt is looked up through its owner, so one student's id never opens another's work.
 */
@RestController
@RequestMapping("/api/portal")
@PreAuthorize("hasRole('STUDENT')")
public class StudentController {

    private static final String LEASE = "X-Attempt-Lease";

    private final PortalAccess access;
    private final StudentViews views;
    private final AttemptService attempts;
    private final Leaderboards leaderboards;
    private final StudentAccounts accounts;
    private final RateLimiter rateLimiter;
    private final LabService labs;
    private final Runner runner;

    public StudentController(PortalAccess access, StudentViews views, AttemptService attempts,
                             Leaderboards leaderboards, StudentAccounts accounts, RateLimiter rateLimiter,
                             LabService labs, Runner runner) {
        this.labs = labs;
        this.runner = runner;
        this.access = access;
        this.views = views;
        this.attempts = attempts;
        this.leaderboards = leaderboards;
        this.accounts = accounts;
        this.rateLimiter = rateLimiter;
    }

    public record PasswordRequest(String current, String next) {}
    public record StartRequest(Boolean takeover) {}
    public record SaveRequest(List<AttemptService.SaveItem> items) {}
    public record EventRequest(String type, Long durationMs, String detail) {}

    @GetMapping("/me")
    public Map<String, Object> me(Authentication auth) {
        return views.me(access.requireStudent(auth));
    }

    @PostMapping("/password")
    public Map<String, Object> password(@RequestBody PasswordRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        accounts.changeOwnPassword(student, body.current(), body.next());
        return views.me(student);
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard(Authentication auth) {
        return views.dashboard(access.requireStudent(auth));
    }

    @GetMapping("/courses/{course}")
    public Map<String, Object> course(@PathVariable String course, Authentication auth) {
        return views.course(access.requireStudent(auth), course);
    }

    @GetMapping("/courses/{course}/rankings")
    public Map<String, Object> rankings(@PathVariable String course, Authentication auth) {
        return views.rankings(access.requireStudent(auth), course);
    }

    @GetMapping("/tests/{id}")
    public Map<String, Object> test(@PathVariable String id, Authentication auth) {
        return views.testDetails(access.requireStudent(auth), id);
    }

    @GetMapping("/tests/{id}/leaderboard")
    public Leaderboards.Board leaderboard(@PathVariable String id, @RequestParam(defaultValue = "course") String scope,
                                          Authentication auth) {
        User student = access.requireStudent(auth);
        Assessment t = attempts.requireVisibleTest(student.getId(), id);
        Enrolment e = access.requireEnrolment(student.getId(), t.getCourseId());
        return leaderboards.forTest(t, student.getId(), "batch".equalsIgnoreCase(scope) ? e.getBatchId() : null);
    }

    /** Starts the test, or carries on with the attempt already open. */
    @PostMapping("/tests/{id}/attempts")
    public Map<String, Object> start(@PathVariable String id, @RequestBody(required = false) StartRequest body,
                                     Authentication auth) {
        User student = access.requireStudent(auth);
        limit("start", student, 20);
        AttemptService.Started started = attempts.start(student, id, body != null && Boolean.TRUE.equals(body.takeover()));
        Map<String, Object> paper = views.paper(started.attempt());
        paper.put("resumed", started.resumed());
        return paper;
    }

    /** The paper while it is being sat; the receipt once it is in. */
    @GetMapping("/attempts/{id}")
    public Map<String, Object> attempt(@PathVariable String id, @RequestHeader(value = LEASE, required = false) String lease,
                                       Authentication auth) {
        User student = access.requireStudent(auth);
        Attempt a = attempts.requireOwn(student, id);
        if (!a.isInProgress()) return views.receipt(a);
        return views.paper(attempts.requireWritable(student, id, lease));
    }

    @PutMapping("/attempts/{id}/answers")
    public Map<String, Object> save(@PathVariable String id, @RequestHeader(value = LEASE, required = false) String lease,
                                    @RequestBody SaveRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("save", student, 240);
        List<AttemptService.Saved> saved = attempts.save(student, id, lease, body.items());
        Attempt a = attempts.requireOwn(student, id);
        return Map.of("saved", saved, "serverNow", access.clock().instant(), "deadlineAt", a.getDeadlineAt());
    }

    @PostMapping("/attempts/{id}/events")
    public AttemptService.EventResult event(@PathVariable String id, @RequestHeader(value = LEASE, required = false) String lease,
                                            @RequestBody EventRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("event", student, 60);
        return attempts.event(student, id, lease, body.type(), body.durationMs(), body.detail());
    }

    /**
     * A photo from the student's own camera during a camera-watched exam: of a moment the model
     * in their browser found unusual, or a routine one. Live video is never sent.
     */
    @PostMapping(value = "/attempts/{id}/camera", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public AttemptService.EventResult cameraPhoto(@PathVariable String id, @RequestHeader(value = LEASE, required = false) String lease,
                                                  @org.springframework.web.bind.annotation.RequestParam String kind,
                                                  @org.springframework.web.bind.annotation.RequestParam org.springframework.web.multipart.MultipartFile photo,
                                                  Authentication auth) {
        User student = access.requireStudent(auth);
        limit("camera", student, 40);
        return cameraWatch.photo(student, id, lease, kind, photo);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.devanshedutech.portal.service.CameraWatch cameraWatch;

    /** Keeps the lease alive and tells the browser the real time left, extra time included. */
    @PostMapping("/attempts/{id}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String id, @RequestHeader(value = LEASE, required = false) String lease,
                                         Authentication auth) {
        User student = access.requireStudent(auth);
        limit("heartbeat", student, 30);
        Attempt a = attempts.requireWritable(student, id, lease);
        return Map.of("serverNow", access.clock().instant(), "deadlineAt", a.getDeadlineAt(),
                "strikes", a.getStrikes(), "status", a.getStatus());
    }

    /** Idempotent: a second press, or a retry after a lost reply, returns the same receipt. */
    @PostMapping("/attempts/{id}/submit")
    public Map<String, Object> submit(@PathVariable String id, @RequestHeader(value = LEASE, required = false) String lease,
                                      Authentication auth) {
        User student = access.requireStudent(auth);
        try {
            Attempt done = attempts.submit(student, id, lease);
            // Lab databases and notebook sessions are closed in the background: the receipt does not wait.
            java.util.concurrent.CompletableFuture.runAsync(() -> labs.cleanUp(done));
            return views.receipt(done);
        } catch (ObjectOptimisticLockingFailureException e) {
            // The expiry job or a second press finished it a moment earlier. That one counts.
            return views.receipt(attempts.requireOwn(student, id));
        }
    }

    // ------------------------------------------------------------------ labs

    public record RunRequest(String language, String source, String stdin, Boolean samples) {}
    public record SqlRequest(String sql, Boolean reset) {}

    /** Which labs can run right now, so the page offers only what works. */
    @GetMapping("/labs/status")
    public Map<String, Object> labStatus(Authentication auth) {
        access.requireStudent(auth);
        Runner.Health h = runner.health();
        return Map.of("available", h.configured() && h.reachable(), "languages", h.languages(), "sql", h.sql(), "ds", h.ds());
    }

    @PostMapping("/attempts/{id}/questions/{questionId}/run")
    public Map<String, Object> run(@PathVariable String id, @PathVariable String questionId,
                                   @RequestHeader(value = LEASE, required = false) String lease,
                                   @RequestBody RunRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("run", student, 15);
        return labs.runCode(student, id, lease, questionId, body.language(), body.source() == null ? "" : body.source(),
                body.stdin(), Boolean.TRUE.equals(body.samples()));
    }

    /** Submit one lab question for grading. The exam carries on. */
    @PostMapping("/attempts/{id}/questions/{questionId}/grade")
    public Map<String, Object> grade(@PathVariable String id, @PathVariable String questionId,
                                     @RequestHeader(value = LEASE, required = false) String lease,
                                     @RequestBody Paper.Response body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("grade", student, 6);
        return labs.submitForGrading(student, id, lease, questionId, body);
    }

    @PostMapping("/attempts/{id}/questions/{questionId}/sql")
    public Map<String, Object> sql(@PathVariable String id, @PathVariable String questionId,
                                   @RequestHeader(value = LEASE, required = false) String lease,
                                   @RequestBody SqlRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("sql", student, 30);
        return labs.runSql(student, id, lease, questionId, body.sql(), Boolean.TRUE.equals(body.reset()));
    }

    public record CellRequest(String code) {}

    @GetMapping("/attempts/{id}/questions/{questionId}/dataset")
    public Map<String, Object> dataset(@PathVariable String id, @PathVariable String questionId, Authentication auth) {
        return labs.dataset(access.requireStudent(auth), id, questionId);
    }

    @GetMapping("/attempts/{id}/questions/{questionId}/dataset/rows")
    public com.devanshedutech.portal.service.Datasets.Page datasetRows(
            @PathVariable String id, @PathVariable String questionId, @RequestParam(defaultValue = "train") String part,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort, @RequestParam(defaultValue = "false") boolean desc,
            @RequestParam(required = false) String q, @RequestParam(required = false) String filterColumn,
            @RequestParam(required = false) String filterValue, Authentication auth) {
        return labs.datasetRows(access.requireStudent(auth), id, questionId, part, page, size, sort, desc, q, filterColumn, filterValue);
    }

    @PostMapping("/attempts/{id}/questions/{questionId}/ds/open")
    public Map<String, Object> dsOpen(@PathVariable String id, @PathVariable String questionId,
                                      @RequestHeader(value = LEASE, required = false) String lease, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("ds-open", student, 6);
        return labs.dsOpen(student, id, lease, questionId);
    }

    @PostMapping("/attempts/{id}/questions/{questionId}/ds/exec")
    public Map<String, Object> dsExec(@PathVariable String id, @PathVariable String questionId,
                                      @RequestHeader(value = LEASE, required = false) String lease,
                                      @RequestBody CellRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("ds-exec", student, 60);
        return labs.dsExec(student, id, lease, questionId, body.code());
    }

    @PostMapping("/attempts/{id}/questions/{questionId}/ds/interrupt")
    public Map<String, Object> dsInterrupt(@PathVariable String id, @PathVariable String questionId,
                                           @RequestHeader(value = LEASE, required = false) String lease, Authentication auth) {
        labs.dsInterrupt(access.requireStudent(auth), id, lease, questionId);
        return Map.of("ok", true);
    }

    @GetMapping("/attempts/{id}/result")
    public Map<String, Object> result(@PathVariable String id, Authentication auth) {
        return views.result(access.requireStudent(auth), id);
    }

    private void limit(String bucket, User student, int perMinute) {
        if (rateLimiter.exceeded("portal-" + bucket, student.getId(), perMinute)) {
            throw new PortalProblem(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", "Too many requests. Wait a few seconds.");
        }
    }
}
