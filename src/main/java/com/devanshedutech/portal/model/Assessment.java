package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** One test. Schedule and limits are columns so they can be queried; the paper is JSON. */
@Entity
@Table(name = "portal_tests", indexes = {@Index(name = "idx_ptest_series", columnList = "series_id"), @Index(name = "idx_ptest_course", columnList = "course_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Assessment {
    @Id
    private String id;

    @Column(name = "series_id", nullable = false)
    private String seriesId;

    @Column(name = "course_id", nullable = false)
    private String courseId;

    @Column(name = "title", nullable = false)
    private String title;

    /** One of TestKind: DAILY_PRACTICE, TOPIC_QUIZ, SECTIONAL, MOCK, FINAL and the lab kinds. */
    @Column(name = "kind", length = 24, nullable = false)
    private String kind;

    /** PRACTICE, STANDARD or STRICT. */
    @Column(name = "policy", length = 12, nullable = false)
    private String policy;

    /** DRAFT, PUBLISHED or CLOSED. Results being visible is a separate timestamp. */
    @Column(name = "status", length = 12, nullable = false)
    private String status;

    /** When students may start. Null opens as soon as it is published. */
    @Column(name = "opens_at")
    private Instant opensAt;

    /** Hard close: nothing is accepted after this, whenever the student started. */
    @Column(name = "closes_at")
    private Instant closesAt;

    @Column(name = "duration_seconds", nullable = false)
    private Integer durationSeconds;

    @Column(name = "max_attempts", nullable = false)
    private Integer maxAttempts;

    /** When results are due to become visible. Null means on manual release only. */
    @Column(name = "release_at")
    private Instant releaseAt;

    /** Set once results are visible to students. */
    @Column(name = "results_released_at")
    private Instant resultsReleasedAt;

    /** Share of a series score. Equal weights unless changed. */
    @Column(name = "weight", nullable = false)
    private Double weight;

    /** Whether missing it counts as zero in the series ranking. */
    @Column(name = "required", nullable = false)
    private Boolean required;

    /** Whether a FREE enrolment may take it. */
    @Column(name = "free_access", nullable = false)
    private Boolean freeAccess;

    /** Bumped on every edit; frozen into each attempt. */
    @Column(name = "version", nullable = false)
    private Integer version;

    /** JSON of Paper.Config: sections, marks, rules. */
    @Column(name = "config", columnDefinition = "TEXT", nullable = false)
    private String config;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    public boolean isPractice() {
        return "PRACTICE".equals(policy);
    }

    /** Closed either by an instructor or because the hard close has passed. */
    public boolean isClosed(Instant now) {
        return "CLOSED".equals(status) || (closesAt != null && !now.isBefore(closesAt));
    }

    /** Practice shows results at once; everything else waits for release. */
    public boolean resultsVisible(Instant now) {
        return isPractice() || resultsReleasedAt != null;
    }
}
