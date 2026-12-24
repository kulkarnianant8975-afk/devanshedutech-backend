package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * One version of a dataset for data science questions.
 *
 * <p>Split once, with a fixed seed, into what students may see (training rows, and the test
 * rows without their answers) and what they may not (the test rows' answers). A version is
 * never edited: a change is a new version, so an old attempt can always be re-scored against
 * exactly the data it was sat on.</p>
 */
@Entity
@Table(name = "portal_datasets", indexes = {@Index(name = "idx_pdata_course", columnList = "course_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Dataset {

    @Id
    private String id;

    @Column(name = "course_id", nullable = false)
    private String courseId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "version", nullable = false)
    private Integer version;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    /** classification, regression or clustering. */
    @Column(name = "task", length = 16, nullable = false)
    private String task;

    @Column(name = "target_column")
    private String targetColumn;

    @Column(name = "id_column", nullable = false)
    private String idColumn;

    /** JSON list of {column, meaning, unit}. */
    @Column(name = "dictionary", columnDefinition = "TEXT")
    private String dictionary;

    /** Training rows, target included. Students get all of it. */
    @Column(name = "train_csv", columnDefinition = "TEXT", nullable = false)
    private String trainCsv;

    /** Test rows without the target. Students predict these. */
    @Column(name = "test_csv", columnDefinition = "TEXT", nullable = false)
    private String testCsv;

    /** JSON map of test row id to its true value. Never leaves the server. */
    @Column(name = "labels", columnDefinition = "TEXT")
    private String labels;

    /** JSON of Datasets.Stats for the training rows, computed once. */
    @Column(name = "stats", columnDefinition = "TEXT")
    private String stats;

    @Column(name = "seed", nullable = false)
    private Integer seed;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;
}
