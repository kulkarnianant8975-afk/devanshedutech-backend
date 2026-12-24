package com.devanshedutech.portal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Work a teacher gives and checks by hand: a daily test (the task for one day) or an assignment
 * (a larger piece of work). Students hand it in as text, a link or a file.
 */
@Entity
@Table(name = "portal_work", indexes = {@Index(name = "idx_pwork_course", columnList = "course_id")})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WorkTask {
    @Id
    private String id;
    @Column(name = "course_id", nullable = false)
    private String courseId;
    /** Null gives it to every batch of the course. */
    @Column(name = "batch_id")
    private String batchId;
    /** DAILY or ASSIGNMENT. */
    @Column(name = "kind", length = 12, nullable = false)
    private String kind;
    @Column(name = "title", nullable = false)
    private String title;
    @Column(name = "instructions", columnDefinition = "TEXT")
    private String instructions;
    /** A page the student should read or use, if any. */
    @Column(name = "link", length = 600)
    private String link;
    @Column(name = "attachment_name")
    private String attachmentName;
    /** The name the teacher's file is kept under on disk. Never shown, never chosen by a person. */
    @Column(name = "attachment_stored", length = 80)
    private String attachmentStored;
    @Column(name = "attachment_size")
    private Long attachmentSize;
    @Column(name = "due_at", nullable = false)
    private Instant dueAt;
    @Column(name = "max_marks", nullable = false)
    private Double maxMarks;
    @Column(name = "allow_text", nullable = false)
    private Boolean allowText;
    @Column(name = "allow_link", nullable = false)
    private Boolean allowLink;
    @Column(name = "allow_file", nullable = false)
    private Boolean allowFile;
    /** Whether work handed in after the due time is still taken (and marked as late). */
    @Column(name = "accept_late", nullable = false)
    private Boolean acceptLate;
    /** DRAFT (only staff see it), PUBLISHED or CLOSED (no more submissions). */
    @Column(name = "status", length = 12, nullable = false)
    private String status;
    @Column(name = "created_by_id")
    private String createdById;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "published_at")
    private Instant publishedAt;
    @Column(name = "updated_at")
    private Instant updatedAt;

    public boolean daily() { return "DAILY".equals(kind); }
}
