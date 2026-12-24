package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** Which course (and optionally batch) an instructor or reviewer may work on. Admins need none. */
@Entity
@Table(name = "portal_staff_scopes", indexes = {@Index(name = "idx_pscope_user", columnList = "user_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StaffScope {
    @Id
    private String id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "course_id", nullable = false)
    private String courseId;

    /** Null means every batch of the course. */
    @Column(name = "batch_id")
    private String batchId;
}
