package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** A named run of tests for one course, optionally limited to one batch. */
@Entity
@Table(name = "portal_series", indexes = {@Index(name = "idx_pseries_course", columnList = "course_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TestSeries {
    @Id
    private String id;

    @Column(name = "course_id", nullable = false)
    private String courseId;

    /** Null means every batch of the course. */
    @Column(name = "batch_id")
    private String batchId;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "module")
    private String module;

    @Column(name = "topic")
    private String topic;

    @Column(name = "difficulty", length = 8)
    private String difficulty;

    /** DRAFT, PUBLISHED or ARCHIVED. */
    @Column(name = "status", length = 12, nullable = false)
    private String status;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;
}
