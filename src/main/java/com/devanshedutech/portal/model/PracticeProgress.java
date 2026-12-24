package com.devanshedutech.portal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** How far one student has got with one practice problem in one track, and the code they last worked on. */
@Entity
@Table(name = "portal_practice_progress",
        uniqueConstraints = @UniqueConstraint(name = "uq_ppractice", columnNames = {"user_id", "track_id", "problem_key"}),
        indexes = {@Index(name = "idx_ppractice_user", columnList = "user_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PracticeProgress {
    @Id
    private String id;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "track_id", length = 24, nullable = false)
    private String trackId;
    @Column(name = "problem_key", length = 60, nullable = false)
    private String problemKey;
    /** ATTEMPTED or SOLVED. */
    @Column(name = "status", length = 12, nullable = false)
    private String status;
    /** The best share of the tests passed so far, 0 to 1. */
    @Column(name = "best_fraction", nullable = false)
    private Double bestFraction;
    /** Points earned: the problem's points times the best share. */
    @Column(name = "points", nullable = false)
    private Integer points;
    @Column(name = "attempts", nullable = false)
    private Integer attempts;
    @Column(name = "last_language", length = 16)
    private String lastLanguage;
    @Column(name = "last_source", columnDefinition = "TEXT")
    private String lastSource;
    @Column(name = "hint_used")
    private Boolean hintUsed;
    @Column(name = "first_at", nullable = false)
    private Instant firstAt;
    @Column(name = "solved_at")
    private Instant solvedAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
