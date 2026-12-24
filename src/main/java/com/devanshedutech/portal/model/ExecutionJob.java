package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * One answer waiting to be graded by the runner. Kept in the database so a restart, or the
 * runner being down for a while, delays a grade instead of losing it.
 */
@Entity
@Table(name = "portal_jobs", indexes = {@Index(name = "idx_pjob_status", columnList = "status"),
        @Index(name = "idx_pjob_attempt", columnList = "attempt_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExecutionJob {

    @Id
    private String id;

    @Column(name = "attempt_id", nullable = false)
    private String attemptId;

    @Column(name = "question_id", nullable = false)
    private String questionId;

    /** QUEUED, RUNNING, DONE or FAILED. */
    @Column(name = "status", length = 10, nullable = false)
    private String status;

    @Column(name = "tries", nullable = false)
    private Integer tries;

    /** Not before this time: how a failed try backs off. */
    @Column(name = "next_try_at", nullable = false)
    private Instant nextTryAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "error")
    private String error;
}
