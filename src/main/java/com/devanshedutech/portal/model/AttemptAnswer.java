package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** The latest saved answer to one question in one attempt. */
@Entity
@Table(name = "portal_answers", uniqueConstraints = @UniqueConstraint(name = "uq_panswer", columnNames = {"attempt_id", "question_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AttemptAnswer {
    @Id
    private String id;

    @Column(name = "attempt_id", nullable = false)
    private String attemptId;

    @Column(name = "question_id", nullable = false)
    private String questionId;

    /** Counts saves. A save carrying an older number than this is refused, never merged. */
    @Column(name = "revision", nullable = false)
    private Integer revision;

    /** JSON of Paper.Response. Null when cleared. */
    @Column(name = "response", columnDefinition = "TEXT")
    private String response;

    @Column(name = "flagged", nullable = false)
    private Boolean flagged;

    @Column(name = "visited", nullable = false)
    private Boolean visited;

    @Column(name = "saved_at")
    private Instant savedAt;

    @Column(name = "awarded")
    private Double awarded;

    @Column(name = "max_marks")
    private Double maxMarks;

    /** AUTO, NEEDS_REVIEW or REVIEWED. Null until the attempt is submitted. */
    @Column(name = "grading", length = 14)
    private String grading;

    @Column(name = "feedback", columnDefinition = "TEXT")
    private String feedback;

    @Column(name = "graded_by_id")
    private String gradedById;

    /**
     * For code and SQL: the answer as it stood when the student last pressed Submit for Grading.
     * When present it is the one marked; otherwise the answer saved when the test ended is.
     */
    @Column(name = "submitted_response", columnDefinition = "TEXT")
    private String submittedResponse;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "submissions")
    private Integer submissions;

    /** What the runner found: cases passed, why one stopped. JSON, already safe to show a student. */
    @Column(name = "auto_feedback", columnDefinition = "TEXT")
    private String autoFeedback;

    /** Fingerprint of the answer that feedback belongs to, so it is never reused for different work. */
    @Column(name = "graded_hash", length = 64)
    private String gradedHash;
}
