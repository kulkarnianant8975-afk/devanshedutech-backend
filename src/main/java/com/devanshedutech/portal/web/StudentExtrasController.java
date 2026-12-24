package com.devanshedutech.portal.web;

import com.devanshedutech.model.User;
import com.devanshedutech.portal.service.AttemptService;
import com.devanshedutech.portal.service.PortalAccess;
import com.devanshedutech.portal.service.PortalProblem;
import com.devanshedutech.portal.service.StudentExtras;
import com.devanshedutech.controller.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Notices, bookmarks, hints, section timers and review requests. Students only, each on their own work. */
@RestController
@RequestMapping("/api/portal")
@PreAuthorize("hasRole('STUDENT')")
public class StudentExtrasController {

    private static final String LEASE = "X-Attempt-Lease";

    private final PortalAccess access;
    private final StudentExtras extras;
    private final AttemptService attempts;
    private final RateLimiter rateLimiter;

    public StudentExtrasController(PortalAccess access, StudentExtras extras, AttemptService attempts, RateLimiter rateLimiter) {
        this.access = access;
        this.extras = extras;
        this.attempts = attempts;
        this.rateLimiter = rateLimiter;
    }

    public record BookmarkRequest(Boolean on) {}
    public record ReviewBody(String questionId, String message) {}

    @GetMapping("/profile")
    public Map<String, Object> profile(Authentication auth) {
        return extras.profile(access.requireStudent(auth));
    }

    @GetMapping("/notices")
    public Map<String, Object> notices(Authentication auth) {
        return extras.notices(access.requireStudent(auth));
    }

    @PostMapping("/notices/read")
    public Map<String, Object> noticesRead(Authentication auth) {
        extras.markNoticesRead(access.requireStudent(auth));
        return Map.of("ok", true);
    }

    @GetMapping("/review")
    public Map<String, Object> reviewList(Authentication auth) {
        return extras.reviewList(access.requireStudent(auth));
    }

    /** The student moved to a section. Starts that section's own clock, if it has one. */
    @PostMapping("/attempts/{id}/sections/{sectionId}/focus")
    public Map<String, Object> focus(@PathVariable String id, @PathVariable String sectionId,
                                     @RequestHeader(value = LEASE, required = false) String lease, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("focus", student, 120);
        return Map.of("sectionTimers", attempts.focus(student, id, lease, sectionId), "serverNow", access.clock().instant());
    }

    @PutMapping("/attempts/{id}/questions/{questionId}/bookmark")
    public Map<String, Object> bookmark(@PathVariable String id, @PathVariable String questionId,
                                        @RequestBody BookmarkRequest body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("bookmark", student, 60);
        return Map.of("on", extras.setBookmark(student, id, questionId, body == null || !Boolean.FALSE.equals(body.on())));
    }

    @PostMapping("/attempts/{id}/questions/{questionId}/hint")
    public Map<String, Object> hint(@PathVariable String id, @PathVariable String questionId,
                                    @RequestHeader(value = LEASE, required = false) String lease, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("hint", student, 30);
        return extras.hint(student, id, lease, questionId);
    }

    @PostMapping("/attempts/{id}/reviews")
    public Map<String, Object> askReview(@PathVariable String id, @RequestBody ReviewBody body, Authentication auth) {
        User student = access.requireStudent(auth);
        limit("review", student, 6);
        return extras.askReview(student, id, body.questionId(), body.message());
    }

    private void limit(String bucket, User student, int perMinute) {
        if (rateLimiter.exceeded("portal-" + bucket, student.getId(), perMinute)) {
            throw new PortalProblem(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", "Too many requests. Wait a few seconds.");
        }
    }
}
