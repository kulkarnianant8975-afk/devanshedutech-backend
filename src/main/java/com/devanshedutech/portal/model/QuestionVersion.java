package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** An immutable copy of a question as it stood at one version. */
@Entity
@Table(name = "portal_question_versions", indexes = {@Index(name = "idx_pqv_question", columnList = "question_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QuestionVersion {
    @Id
    private String id;

    @Column(name = "question_id", nullable = false)
    private String questionId;

    @Column(name = "version", nullable = false)
    private Integer version;

    @Column(name = "body", columnDefinition = "TEXT", nullable = false)
    private String body;

    @Column(name = "answer_key", columnDefinition = "TEXT")
    private String answerKey;

    @Column(name = "saved_by_id")
    private String savedById;

    @Column(name = "saved_at")
    private Instant savedAt;
}
