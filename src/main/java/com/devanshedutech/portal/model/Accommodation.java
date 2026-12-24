package com.devanshedutech.portal.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/** An approved adjustment for one student: extra time, or use of the clipboard in a strict exam. */
@Entity
@Table(name = "portal_accommodations", indexes = {@Index(name = "idx_paccom_user", columnList = "user_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Accommodation {
    @Id
    private String id;
    @Column(name = "user_id", nullable = false)
    private String userId;
    /** Null applies to every course the student takes. */
    @Column(name = "course_id")
    private String courseId;
    /** Added to every test's time limit, as a percentage of it. */
    @Column(name = "extra_time_percent", nullable = false)
    private Integer extraTimePercent;
    /** Lets copy and paste work in a strict exam, for a student who needs assistive software. */
    @Column(name = "allow_clipboard", nullable = false)
    private Boolean allowClipboard;
    @Column(name = "note")
    private String note;
    @Column(name = "created_by_id")
    private String createdById;
    @Column(name = "created_at")
    private Instant createdAt;
}
