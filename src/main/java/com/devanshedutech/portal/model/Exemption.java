package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** An approved reason a student need not sit a test. Takes it out of their series denominator. */
@Entity
@Table(name = "portal_exemptions", uniqueConstraints = @UniqueConstraint(name = "uq_pexempt", columnNames = {"test_id", "user_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Exemption {
    @Id
    private String id;

    @Column(name = "test_id", nullable = false)
    private String testId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;
}
