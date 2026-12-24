package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** Links a portal login to the CRM lead it was created from. The user row holds the credentials. */
@Entity
@Table(name = "portal_students", indexes = {@Index(name = "idx_pstudent_phone", columnList = "phone"), @Index(name = "idx_pstudent_lead", columnList = "lead_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentProfile {
    @Id
    @Column(name = "user_id")
    private String userId;

    @Column(name = "lead_id")
    private String leadId;

    /** Digits only, with country code; lets a student sign in with their mobile number. */
    @Column(name = "phone", length = 20)
    private String phone;

    /** What other students see on a leaderboard instead of the real name. */
    @Column(name = "alias", length = 32)
    private String alias;

    /** True until the student replaces the one-time password staff handed over. */
    @Column(name = "must_change_password")
    private Boolean mustChangePassword;

    @Column(name = "created_by_id")
    private String createdById;

    @Column(name = "created_at")
    private Instant createdAt;
}
