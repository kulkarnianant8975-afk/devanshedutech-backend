package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/** A student asking for a question or a score to be looked at again. */
@Entity
@Table(name = "portal_reviews", indexes = {@Index(name = "idx_previews_course", columnList = "course_id"), @Index(name = "idx_previews_attempt", columnList = "attempt_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReviewRequest {
    @Id
    private String id;
    @Column(name = "attempt_id", nullable = false)
    private String attemptId;
    @Column(name = "test_id", nullable = false)
    private String testId;
    @Column(name = "course_id", nullable = false)
    private String courseId;
    @Column(name = "user_id", nullable = false)
    private String userId;
    /** Null when the request is about the attempt as a whole, such as an integrity decision. */
    @Column(name = "question_id")
    private String questionId;
    @Column(name = "message", columnDefinition = "TEXT", nullable = false)
    private String message;
    /** OPEN, ACCEPTED or DECLINED. */
    @Column(name = "status", length = 10, nullable = false)
    private String status;
    @Column(name = "reply", columnDefinition = "TEXT")
    private String reply;
    @Column(name = "handled_by_id")
    private String handledById;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "handled_at")
    private Instant handledAt;
}
