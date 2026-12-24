package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** One sitting of one test by one student, with the paper frozen as it was at the start. */
@Entity
@Table(name = "portal_attempts", uniqueConstraints = @UniqueConstraint(name = "uq_pattempt", columnNames = {"test_id", "user_id", "attempt_number"}), indexes = {@Index(name = "idx_pattempt_user", columnList = "user_id"), @Index(name = "idx_pattempt_status", columnList = "status")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Attempt {
    @Id
    private String id;

    @Column(name = "test_id", nullable = false)
    private String testId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "attempt_number", nullable = false)
    private Integer attemptNumber;

    /** The student's batch when they started, so a later move does not change old rankings. */
    @Column(name = "batch_id")
    private String batchId;

    /** One of AttemptStatus. */
    @Column(name = "status", length = 16, nullable = false)
    private String status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    /** The server's deadline, extra time included. The only clock that counts. */
    @Column(name = "deadline_at", nullable = false)
    private Instant deadlineAt;

    @Column(name = "extra_seconds", nullable = false)
    private Integer extraSeconds;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    /** STUDENT, EXPIRY, STAFF or POLICY. */
    @Column(name = "finalized_by", length = 8)
    private String finalizedBy;

    @Column(name = "receipt_id", length = 24)
    private String receiptId;

    /** Questions, options and order as shown to the student. JSON of Paper.Frozen. */
    @Column(name = "snapshot", columnDefinition = "TEXT", nullable = false)
    private String snapshot;

    /** Answer keys and scoring for exactly those questions. Never sent to a student. */
    @Column(name = "key_snapshot", columnDefinition = "TEXT", nullable = false)
    private String keySnapshot;

    /** The one browser session allowed to write to this attempt. */
    @Column(name = "lease_id", length = 40)
    private String leaseId;

    @Column(name = "lease_seen_at")
    private Instant leaseSeenAt;

    @Column(name = "score")
    private Double score;

    @Column(name = "max_score")
    private Double maxScore;

    @Column(name = "percent")
    private Double percent;

    @Column(name = "passed")
    private Boolean passed;

    @Column(name = "graded_at")
    private Instant gradedAt;

    /** Confirmed integrity incidents, after related events are merged. */
    @Column(name = "strikes", nullable = false)
    private Integer strikes;

    @Column(name = "flagged_for_review", nullable = false)
    private Boolean flaggedForReview;

    /** Set by staff to take an attempt out of the rankings, with a reason in the audit trail. */
    @Column(name = "voided", nullable = false)
    private Boolean voided;

    /** Which section the student is in and how long each has had. JSON of AttemptService.SectionState. */
    @Column(name = "section_state", columnDefinition = "TEXT")
    private String sectionState;

    /** True when an approved accommodation lets this student use the clipboard in a strict exam. */
    @Column(name = "clipboard_allowed")
    private Boolean clipboardAllowed;

    @Version
    @Column(name = "lock_version")
    private Long lockVersion;

    public boolean isInProgress() {
        return "IN_PROGRESS".equals(status);
    }
}
