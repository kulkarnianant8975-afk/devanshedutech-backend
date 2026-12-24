package com.devanshedutech.portal.web;

import com.devanshedutech.controller.RateLimiter;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.PracticeService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The practice area. Students only; every student may practise every track. Each call acts on
 * the signed-in student's own progress: there is no student id in any address to tamper with.
 */
@RestController
@RequestMapping("/api/portal/practice")
@PreAuthorize("hasRole('STUDENT')")
public class PracticeController {

    private final PortalAccess access;
    private final PracticeService practice;
    private final RateLimiter rateLimiter;

    public PracticeController(PortalAccess access, PracticeService practice, RateLimiter rateLimiter) {
        this.access = access;
        this.practice = practice;
        this.rateLimiter = rateLimiter;
    }

    public record RunRequest(String source, String stdin, Boolean samples) {}
    public record SqlRequest(String sql, Boolean reset) {}
    public record SubmitRequest(String source, String text) {}

    @GetMapping
    public Map<String, Object> home(Authentication auth) {
        return practice.home(access.requireStudent(auth));
    }

    @GetMapping("/{track}")
    public Map<String, Object> track(@PathVariable String track, Authentication auth) {
        return practice.track(access.requireStudent(auth), track);
    }

    @GetMapping("/{track}/{problem}")
    public Map<String, Object> problem(@PathVariable String track, @PathVariable String problem, Authentication auth) {
        return practice.problem(access.requireStudent(auth), track, problem);
    }

    @PostMapping("/{track}/{problem}/hint")
    public Map<String, Object> hint(@PathVariable String track, @PathVariable String problem, Authentication auth) {
        return practice.hint(access.requireStudent(auth), track, problem);
    }

    @PostMapping("/{track}/{problem}/run")
    public Map<String, Object> run(@PathVariable String track, @PathVariable String problem, @RequestBody RunRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("practice-run", student, 20);
        return practice.run(student, track, problem, body.source(), body.stdin(), Boolean.TRUE.equals(body.samples()));
    }

    @PostMapping("/{track}/{problem}/sql")
    public Map<String, Object> sql(@PathVariable String track, @PathVariable String problem, @RequestBody SqlRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("practice-run", student, 20);
        return practice.runSql(student, track, problem, body.sql(), Boolean.TRUE.equals(body.reset()));
    }

    /** Judges the code on every test and records the result. */
    @PostMapping("/{track}/{problem}/submit")
    public Map<String, Object> submit(@PathVariable String track, @PathVariable String problem, @RequestBody SubmitRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("practice-submit", student, 8);
        return practice.submit(student, track, problem, body.source() != null ? body.source() : body.text());
    }

    private void limit(String bucket, User student, int perMinute) {
        if (rateLimiter.exceeded(bucket, student.getId(), perMinute)) {
            throw new PortalProblem(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", "That is a lot of runs in one minute. Wait a few seconds and try again.");
        }
    }
}
