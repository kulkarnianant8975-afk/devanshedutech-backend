package com.devanshedutech.portal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** What one student handed in for one piece of work, and what the teacher said about it. */
@Entity
@Table(name = "portal_work_submissions",
        uniqueConstraints = @UniqueConstraint(name = "uq_pworksub", columnNames = {"work_id", "user_id"}),
        indexes = {@Index(name = "idx_pworksub_user", columnList = "user_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WorkSubmission {
    @Id
    private String id;
    @Column(name = "work_id", nullable = false)
    private String workId;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "answer_text", columnDefinition = "TEXT")
    private String text;
    @Column(name = "link", length = 600)
    private String link;
    @Column(name = "file_name")
    private String fileName;
    @Column(name = "file_stored", length = 80)
    private String fileStored;
    @Column(name = "file_size")
    private Long fileSize;
    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;
    @Column(name = "late", nullable = false)
    private Boolean late;
    /** SUBMITTED (waiting for the teacher), CHECKED, or REDO (sent back to be done again). */
    @Column(name = "status", length = 12, nullable = false)
    private String status;
    @Column(name = "marks")
    private Double marks;
    @Column(name = "feedback", columnDefinition = "TEXT")
    private String feedback;
    @Column(name = "checked_by_id")
    private String checkedById;
    @Column(name = "checked_at")
    private Instant checkedAt;
    /** How many times it has been handed in. */
    @Column(name = "times", nullable = false)
    private Integer times;
}
