package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/** A question a student marked to come back to. */
@Entity
@Table(name = "portal_bookmarks", uniqueConstraints = @UniqueConstraint(name = "uq_pbookmark", columnNames = {"user_id", "question_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Bookmark {
    @Id
    private String id;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "question_id", nullable = false)
    private String questionId;
    @Column(name = "attempt_id", nullable = false)
    private String attemptId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
