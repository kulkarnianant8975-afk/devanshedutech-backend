package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** One incident during an attempt. Related browser events within a few seconds are merged into it. */
@Entity
@Table(name = "portal_integrity_events", indexes = {@Index(name = "idx_pevent_attempt", columnList = "attempt_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IntegrityEvent {
    @Id
    private String id;

    @Column(name = "attempt_id", nullable = false)
    private String attemptId;

    /** VISIBILITY_HIDDEN, WINDOW_LEFT, FULLSCREEN_EXIT, WINDOW_BLUR, CLIPBOARD_BLOCKED, CONFLICTING_SESSION, RECONNECT, OFFLINE. */
    @Column(name = "type", length = 64, nullable = false)
    private String type;

    /** INTEGRITY counts towards the threshold; WEAK and NETWORK never do. */
    @Column(name = "category", length = 10, nullable = false)
    private String category;

    /** When the server first received it. The browser's clock is not trusted. */
    @Column(name = "server_at", nullable = false)
    private Instant serverAt;

    @Column(name = "last_at", nullable = false)
    private Instant lastAt;

    /** How many browser events were merged into this incident. */
    @Column(name = "merged", nullable = false)
    private Integer merged;

    /** How long the student was away, when the browser could tell. */
    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "detail")
    private String detail;
}
