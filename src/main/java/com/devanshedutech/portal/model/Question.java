package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** A question in the bank. The current content; every saved version is kept in QuestionVersion. */
@Entity
@Table(name = "portal_questions", indexes = {@Index(name = "idx_pq_course", columnList = "course_id"), @Index(name = "idx_pq_topic", columnList = "topic")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Question {
    @Id
    private String id;

    @Column(name = "course_id", nullable = false)
    private String courseId;

    /** One of QuestionType. Stored as text so a new type never needs a constraint change. */
    @Column(name = "type", length = 32, nullable = false)
    private String type;

    @Column(name = "title")
    private String title;

    @Column(name = "module")
    private String module;

    @Column(name = "topic")
    private String topic;

    /** Comma-separated, lower case. */
    @Column(name = "tags")
    private String tags;

    /** EASY, MEDIUM or HARD. */
    @Column(name = "difficulty", length = 8)
    private String difficulty;

    /** DRAFT, ACTIVE or ARCHIVED. Only ACTIVE questions can be put in a published test. */
    @Column(name = "status", length = 12, nullable = false)
    private String status;

    @Column(name = "version", nullable = false)
    private Integer version;

    /** What the student sees: prompt, options, snippet. JSON of Paper.Body. */
    @Column(name = "body", columnDefinition = "TEXT", nullable = false)
    private String body;

    /** What only the server sees: correct answers, tolerance, explanation. JSON of Paper.Key. */
    @Column(name = "answer_key", columnDefinition = "TEXT")
    private String answerKey;

    @Column(name = "default_marks")
    private Double defaultMarks;

    /** The version whose reference solution last passed its own tests in the runner. */
    @Column(name = "verified_version")
    private Integer verifiedVersion;

    /** Why the last check failed, in words for the instructor. Null when it passed. */
    @Column(name = "verify_note", columnDefinition = "TEXT")
    private String verifyNote;

    /**
     * Set on a copy made when a test is given to another course: the question it was copied from.
     * Giving the same test to that course again then uses the copy that is already there.
     */
    @Column(name = "copied_from_id")
    private String copiedFromId;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;
}
