package com.devanshedutech.portal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** One press of Submit in the practice area: what was sent and how it did. */
@Entity
@Table(name = "portal_practice_submissions", indexes = {@Index(name = "idx_ppsub_user", columnList = "user_id"),
        @Index(name = "idx_ppsub_problem", columnList = "track_id, problem_key")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PracticeSubmission {
    @Id
    private String id;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "track_id", length = 24, nullable = false)
    private String trackId;
    @Column(name = "problem_key", length = 60, nullable = false)
    private String problemKey;
    @Column(name = "language", length = 16)
    private String language;
    @Column(name = "source", columnDefinition = "TEXT")
    private String source;
    /** ACCEPTED, PARTIAL, WRONG or COMPILE_ERROR. */
    @Column(name = "verdict", length = 16, nullable = false)
    private String verdict;
    @Column(name = "passed", nullable = false)
    private Integer passed;
    @Column(name = "total", nullable = false)
    private Integer total;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
