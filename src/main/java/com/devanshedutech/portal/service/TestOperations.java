package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Assessment;
import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.repo.AssessmentRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

/** Running a test once it is published: closing it, releasing results, and the background sweep. */
@Slf4j
@Service
public class TestOperations {

    private final AssessmentRepository tests;
    private final AttemptRepository attempts;
    private final AttemptService attemptService;
    private final PortalAccess access;
    private final boolean enabled;

    @org.springframework.beans.factory.annotation.Autowired
    private Notifier notifier;

    public TestOperations(AssessmentRepository tests, AttemptRepository attempts, AttemptService attemptService,
                          PortalAccess access, @Value("${app.portal.enabled:false}") boolean enabled) {
        this.tests = tests;
        this.attempts = attempts;
        this.attemptService = attemptService;
        this.access = access;
        this.enabled = enabled;
    }

    /** Ends the test now for everyone. What each student had saved is submitted for them. */
    @Transactional
    public Assessment close(String testId) {
        Assessment t = require(testId);
        if ("DRAFT".equals(t.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This test was never published.");
        }
        attemptService.finalizeAllFor(testId);
        t.setStatus("CLOSED");
        if (t.getClosedAt() == null) t.setClosedAt(access.clock().instant());
        return tests.save(t);
    }

    public long awaitingReview(String testId) {
        return attempts.findByTestId(testId).stream()
                .filter(a -> Kinds.AWAITING_REVIEW.equals(a.getStatus()) && !Boolean.TRUE.equals(a.getVoided())).count();
    }

    /** Makes results and ranks visible. Refused while the test is open or answers are unmarked. */
    @Transactional
    public Assessment release(String testId) {
        Assessment t = require(testId);
        Instant now = access.clock().instant();
        if (t.isPractice()) return t;
        if (!t.isClosed(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The test is still open. Close it first, so nobody sees results while others are sitting it.");
        }
        if (attempts.findByTestId(testId).stream().anyMatch(Attempt::isInProgress)) attemptService.finalizeAllFor(testId);
        long pending = awaitingReview(testId);
        if (pending > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    pending + (pending == 1 ? " attempt still has" : " attempts still have") + " answers to mark.");
        }
        boolean first = t.getResultsReleasedAt() == null;
        if (first) t.setResultsReleasedAt(now);
        Assessment saved = tests.save(t);
        if (first && notifier != null) AttemptService.afterCommit(() -> notifier.resultsReleased(saved));
        return saved;
    }

    /** Pulls results back, for the rare case they went out by mistake. */
    @Transactional
    public Assessment unrelease(String testId) {
        Assessment t = require(testId);
        t.setResultsReleasedAt(null);
        return tests.save(t);
    }

    /**
     * Every twenty seconds: finish attempts whose time ran out with the browser closed, and
     * release results that were scheduled and are ready.
     */
    @Scheduled(fixedDelayString = "${app.portal.sweep-ms:20000}", initialDelayString = "${app.portal.sweep-ms:20000}")
    public void sweep() {
        if (!enabled) return;
        try {
            int finished = attemptService.finalizeExpired();
            if (finished > 0) log.info("Portal sweep finished {} expired attempt(s)", finished);
        } catch (RuntimeException e) {
            log.error("Portal sweep could not finish expired attempts", e);
        }
        Instant now = access.clock().instant();
        for (Assessment t : tests.findDueForRelease(now)) {
            try {
                if (t.isClosed(now) && awaitingReview(t.getId()) == 0) release(t.getId());
            } catch (RuntimeException e) {
                log.warn("Scheduled release of test {} is waiting: {}", t.getId(), e.getMessage());
            }
        }
    }

    private Assessment require(String id) {
        return tests.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That test no longer exists."));
    }
}
