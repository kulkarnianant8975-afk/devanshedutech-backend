package com.devanshedutech.portal.service;

import com.devanshedutech.portal.model.Attempt;
import com.devanshedutech.portal.model.AttemptAnswer;
import com.devanshedutech.portal.model.ExecutionJob;
import com.devanshedutech.portal.model.Kinds;
import com.devanshedutech.portal.model.Paper;
import com.devanshedutech.portal.repo.AttemptAnswerRepository;
import com.devanshedutech.portal.repo.AttemptRepository;
import com.devanshedutech.portal.repo.ExecutionJobRepository;
import com.devanshedutech.portal.runner.Runner;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Works through the grading queue.
 *
 * <p>A job that fails because the runner is away is tried again, further apart each time. If
 * it still cannot be graded the answer goes to a person with a note saying why. At no point
 * does an outage become a mark of zero.</p>
 */
@Slf4j
@Service
public class JobWorker {

    /** Seconds to wait before each retry: about eleven minutes in all before a person is asked. */
    static final int[] BACKOFF = {5, 15, 30, 60, 120, 180, 240};

    private final ExecutionJobRepository jobs;
    private final AttemptRepository attempts;
    private final AttemptAnswerRepository answers;
    private final AttemptService attemptService;
    private final LabGrading grading;
    private final PortalAccess access;
    private final boolean enabled;
    private final int threads;
    private final ExecutorService pool;
    private final AtomicInteger busy = new AtomicInteger();

    public JobWorker(ExecutionJobRepository jobs, AttemptRepository attempts, AttemptAnswerRepository answers,
                     AttemptService attemptService, LabGrading grading, PortalAccess access,
                     @Value("${app.portal.enabled:false}") boolean enabled,
                     @Value("${app.portal.runner.grading-threads:2}") int threads) {
        this.jobs = jobs;
        this.attempts = attempts;
        this.answers = answers;
        this.attemptService = attemptService;
        this.grading = grading;
        this.access = access;
        this.enabled = enabled;
        this.threads = Math.max(1, threads);
        this.pool = Executors.newFixedThreadPool(this.threads, r -> {
            Thread t = new Thread(r, "portal-grader");
            t.setDaemon(true);
            return t;
        });
    }

    /** Anything left RUNNING by a restart was not finished: it goes back in the queue. */
    @PostConstruct
    void recover() {
        if (!enabled) return;
        try {
            for (ExecutionJob j : jobs.findByStatus("RUNNING")) {
                j.setStatus("QUEUED");
                j.setNextTryAt(Instant.now());
                jobs.save(j);
            }
        } catch (RuntimeException e) {
            log.warn("Could not look for unfinished grading jobs at start-up: {}", e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }

    @Scheduled(fixedDelayString = "${app.portal.runner.poll-ms:1500}", initialDelayString = "5000")
    public void poll() {
        if (!enabled) return;
        int free = threads - busy.get();
        if (free <= 0) return;
        List<ExecutionJob> due;
        try {
            due = jobs.findDue(access.clock().instant());
        } catch (RuntimeException e) {
            return;
        }
        for (ExecutionJob job : due.stream().limit(free).toList()) {
            job.setStatus("RUNNING");
            jobs.save(job);
            busy.incrementAndGet();
            pool.submit(() -> {
                try {
                    run(job.getId());
                } finally {
                    busy.decrementAndGet();
                }
            });
        }
    }

    /** Grades one queued answer. Public so tests can drive the queue without waiting for the timer. */
    public void run(String jobId) {
        ExecutionJob job = jobs.findById(jobId).orElse(null);
        if (job == null || "DONE".equals(job.getStatus())) return;
        try {
            Attempt a = attempts.findById(job.getAttemptId()).orElseThrow();
            Paper.FrozenQuestion q = attemptService.frozenOf(a).allQuestions().stream()
                    .filter(x -> x.id().equals(job.getQuestionId())).findFirst().orElseThrow();
            AttemptAnswer row = answers.findByAttemptIdAndQuestionId(a.getId(), q.id()).orElseThrow();
            Paper.Response counted = AttemptService.counted(row);
            LabGrading.Graded graded = grading.grade(q, attemptService.keysOf(a).get(q.id()), counted);
            store(row, graded, counted);
            finish(job, "DONE", null);
        } catch (Runner.Unavailable e) {
            retryOrGiveUp(job, e.getMessage());
            return;
        } catch (RuntimeException e) {
            log.error("Grading job {} failed", jobId, e);
            retryOrGiveUp(job, "Automatic grading failed.");
            return;
        }
        // The mark is stored. Totalling the attempt is a separate step: it must never send a
        // finished job back to be graded again.
        settle(job.getAttemptId());
    }

    /**
     * Re-totals an attempt after a mark has landed. Several answers of one attempt are often
     * graded at the same moment, and each wants to write the total; whoever loses that race
     * reads the answers again and tries once more, so the total that stays is always computed
     * from every mark that has been stored.
     */
    private void settle(String attemptId) {
        for (int attempt = 1; ; attempt++) {
            try {
                attemptService.settle(attemptId);
                return;
            } catch (org.springframework.dao.OptimisticLockingFailureException e) {
                if (attempt >= 8) {
                    log.warn("Attempt {} could not be re-totalled after a grade; the next grade or a staff action will do it.", attemptId);
                    return;
                }
                try {
                    Thread.sleep(25L * attempt + java.util.concurrent.ThreadLocalRandom.current().nextInt(40));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void store(AttemptAnswer row, LabGrading.Graded graded, Paper.Response counted) {
        row.setAwarded(graded.awarded());
        row.setGrading(graded.grading());
        row.setAutoFeedback(graded.feedback());
        row.setGradedHash(LabGrading.fingerprint(counted));
        answers.save(row);
    }

    private void retryOrGiveUp(ExecutionJob job, String why) {
        int tries = job.getTries() + 1;
        job.setTries(tries);
        job.setError(why == null ? null : why.substring(0, Math.min(why.length(), 250)));
        if (tries <= BACKOFF.length) {
            job.setStatus("QUEUED");
            job.setNextTryAt(access.clock().instant().plusSeconds(BACKOFF[tries - 1]));
            jobs.save(job);
            return;
        }
        // Still no runner. A person marks it, and is told why it reached them.
        answers.findByAttemptIdAndQuestionId(job.getAttemptId(), job.getQuestionId()).ifPresent(row -> {
            if (Kinds.GRADING_QUEUED.equals(row.getGrading())) {
                row.setAwarded(0.0);
                row.setGrading(Scoring.NEEDS_REVIEW);
                row.setAutoFeedback(Json.write(Map.of("kind", "UNAVAILABLE",
                        "message", "Automatic grading could not run, so your instructor will mark this answer.")));
                answers.save(row);
            }
        });
        finish(job, "FAILED", job.getError());
        settle(job.getAttemptId());
    }

    private void finish(ExecutionJob job, String status, String error) {
        job.setStatus(status);
        job.setError(error);
        job.setFinishedAt(access.clock().instant());
        jobs.save(job);
    }

    /** Puts an answer a person was asked to mark back on the queue, once the runner is back. */
    public int requeue(String attemptId) {
        int n = 0;
        Attempt a = attempts.findById(attemptId).orElse(null);
        if (a == null || a.isInProgress()) return 0;
        for (AttemptAnswer row : answers.findByAttemptId(attemptId)) {
            if (row.getAutoFeedback() != null && row.getAutoFeedback().contains("\"UNAVAILABLE\"") && Scoring.NEEDS_REVIEW.equals(row.getGrading())) {
                row.setGrading(Kinds.GRADING_QUEUED);
                row.setAwarded(null);
                row.setGradedHash(null);
                answers.save(row);
                jobs.save(ExecutionJob.builder().id(java.util.UUID.randomUUID().toString()).attemptId(attemptId)
                        .questionId(row.getQuestionId()).status("QUEUED").tries(0)
                        .nextTryAt(access.clock().instant()).createdAt(access.clock().instant()).build());
                n++;
            }
        }
        if (n > 0) settle(attemptId);
        return n;
    }

    /**
     * Marks every program, query and notebook of one finished attempt again, from what the
     * student submitted. For use after the checker itself has been corrected. A mark a person
     * gave by hand is left alone.
     */
    public int remark(String attemptId) {
        int n = 0;
        Attempt a = attempts.findById(attemptId).orElse(null);
        if (a == null || a.isInProgress() || Boolean.TRUE.equals(a.getVoided())) return 0;
        java.util.Set<String> waiting = new java.util.HashSet<>();
        for (ExecutionJob j : jobs.findByAttemptId(attemptId)) {
            if ("QUEUED".equals(j.getStatus()) || "RUNNING".equals(j.getStatus())) waiting.add(j.getQuestionId());
        }
        for (AttemptAnswer row : answers.findByAttemptId(attemptId)) {
            if (row.getAutoFeedback() == null || Scoring.REVIEWED.equals(row.getGrading()) || waiting.contains(row.getQuestionId())) continue;
            if (!row.getAutoFeedback().contains("\"kind\"")) continue;   // only answers the runner marked carry its report
            row.setGrading(Kinds.GRADING_QUEUED);
            row.setAwarded(null);
            row.setGradedHash(null);
            answers.save(row);
            jobs.save(ExecutionJob.builder().id(java.util.UUID.randomUUID().toString()).attemptId(attemptId)
                    .questionId(row.getQuestionId()).status("QUEUED").tries(0)
                    .nextTryAt(access.clock().instant()).createdAt(access.clock().instant()).build());
            n++;
        }
        if (n > 0) settle(attemptId);
        return n;
    }

    public Map<String, Object> queueState() {
        return Map.of("queued", jobs.countByStatus("QUEUED"), "running", jobs.countByStatus("RUNNING"),
                "failed", jobs.countByStatus("FAILED"));
    }
}
