package com.devanshedutech.portal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * One photo taken by a student's own camera during a watched exam. The picture itself is a
 * file in the media folder; this row says whose it is and why it was taken. Photos are deleted
 * after the retention period.
 */
@Entity
@Table(name = "portal_camera_photos", indexes = {@Index(name = "idx_portal_camera_attempt", columnList = "attempt_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CameraPhoto {
    @Id
    private String id;

    @Column(name = "attempt_id", nullable = false)
    private String attemptId;

    /** PHONE, PEOPLE, NO_FACE (these count), LOOKING_AWAY (noted only), START and ROUTINE (taken at intervals). */
    @Column(name = "kind", length = 20, nullable = false)
    private String kind;

    /** Whether this photo's moment counted as breaking a rule of the exam. */
    @Column(name = "counted", nullable = false)
    private Boolean counted;

    /** When the server received it. The browser's clock is not trusted. */
    @Column(name = "taken_at", nullable = false)
    private Instant takenAt;

    /** The file's name inside the camera folder: a random id, never anything the browser sent. */
    @Column(name = "stored", nullable = false)
    private String stored;

    @Column(name = "size_bytes", nullable = false)
    private Long size;
}
