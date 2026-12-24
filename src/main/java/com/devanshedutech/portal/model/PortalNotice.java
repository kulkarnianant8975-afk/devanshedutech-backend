package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/** Something a student is told: a receipt, a reminder, results being out. */
@Entity
@Table(name = "portal_notices", indexes = {@Index(name = "idx_pnotice_user", columnList = "user_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PortalNotice {
    @Id
    private String id;
    @Column(name = "user_id", nullable = false)
    private String userId;
    /** RECEIPT, RESULT_RELEASED, TEST_OPENS, TEST_CLOSING or REVIEW_REPLY. */
    @Column(name = "kind", length = 20, nullable = false)
    private String kind;
    @Column(name = "title", nullable = false)
    private String title;
    @Column(name = "body", columnDefinition = "TEXT")
    private String body;
    /** Where in the portal it leads. */
    @Column(name = "link")
    private String link;
    /** One notice per student, kind and subject: sending twice finds this already taken. */
    @Column(name = "dedupe_key", length = 160, nullable = false, unique = true)
    private String dedupeKey;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "read_at")
    private Instant readAt;
}
