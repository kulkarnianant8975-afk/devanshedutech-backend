package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** One student in one course. Access to tests follows this row, not the lead. */
@Entity
@Table(name = "portal_enrolments", uniqueConstraints = @UniqueConstraint(name = "uq_penrol_user_course", columnNames = {"user_id", "course_id"}), indexes = {@Index(name = "idx_penrol_course", columnList = "course_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Enrolment {
    @Id
    private String id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "course_id", nullable = false)
    private String courseId;

    @Column(name = "batch_id")
    private String batchId;

    /** ACTIVE, PAUSED or REVOKED. Expiry is a date, not a status, so it needs no job to flip it. */
    @Column(name = "status", length = 16, nullable = false)
    private String status;

    /** FREE sees only tests marked free; PAID sees everything published for the course. */
    @Column(name = "access_type", length = 8, nullable = false)
    private String accessType;

    /** Last day of access, inclusive. Null never expires. */
    @Column(name = "expires_on")
    private LocalDate expiresOn;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;

    public boolean isExpired(LocalDate today) {
        return expiresOn != null && today.isAfter(expiresOn);
    }

    /** Whether this enrolment currently lets the student start anything. */
    public boolean isUsable(LocalDate today) {
        return "ACTIVE".equals(status) && !isExpired(today);
    }
}
