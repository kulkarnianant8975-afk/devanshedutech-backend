package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** Every change to a score after first grading: manual marks, regrades and overrides. */
@Entity
@Table(name = "portal_score_changes", indexes = {@Index(name = "idx_pchange_attempt", columnList = "attempt_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ScoreChange {
    @Id
    private String id;

    @Column(name = "attempt_id", nullable = false)
    private String attemptId;

    @Column(name = "question_id")
    private String questionId;

    /** MANUAL_MARK, REGRADE or OVERRIDE. */
    @Column(name = "kind", length = 12, nullable = false)
    private String kind;

    @Column(name = "old_score")
    private Double oldScore;

    @Column(name = "new_score")
    private Double newScore;

    @Column(name = "reason", columnDefinition = "TEXT")
    private String reason;

    @Column(name = "by_id")
    private String byId;

    @Column(name = "at", nullable = false)
    private Instant at;
}
