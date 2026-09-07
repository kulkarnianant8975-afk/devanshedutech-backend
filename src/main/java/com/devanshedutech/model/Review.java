package com.devanshedutech.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.GenericGenerator;

import java.time.LocalDateTime;

/**
 * What a student said about the course, in their own words.
 *
 * <p>Separate from {@link PlacedStudent}, which is placement news — a company, a role, a salary.
 * A review is a different claim: somebody saying the teaching was worth it. Storing one in the
 * other would mean inventing a company and a package for a student who simply liked the classes,
 * and a marketing page built on invented fields is one nobody trusts twice.</p>
 *
 * <p>Every part of it is optional except the name and the review itself. A student who sends a
 * paragraph on WhatsApp and no photograph is still a review worth showing; requiring a video
 * would mean most of them never get published.</p>
 */
@Entity
@Table(name = "reviews")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Review {

    @Id
    @GeneratedValue(generator = "uuid2")
    @GenericGenerator(name = "uuid2", strategy = "org.hibernate.id.UUIDGenerator")
    private String id;

    @Column(nullable = false)
    private String studentName;

    /** Free text rather than a course id: an old review outlives a renamed or retired course. */
    private String courseName;

    /** The review itself. Long, because students write paragraphs and truncating them is rude. */
    @Column(columnDefinition = "TEXT")
    private String reviewText;

    /** Their photograph, on a CDN, as mentors and placed students already are. */
    @Column(length = 1000)
    private String imageUrl;

    /**
     * The video, if there is one.
     *
     * <p>Any URL: a file uploaded to the Media Library, a YouTube link, a Drive link. Kept as a
     * URL rather than a foreign key to an asset so that a review can outlive the file it points
     * at — a broken video should not delete the words a student wrote.</p>
     */
    @Column(length = 1000)
    private String videoUrl;

    /** Out of five. Null when nobody asked, which is not the same as nought. */
    private Integer rating;

    /**
     * Whether the public site shows it.
     *
     * <p>Off by default, deliberately. Reviews arrive by WhatsApp and get typed in before anybody
     * has checked the spelling or asked the student whether their face may go on a website.</p>
     */
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    @Builder.Default
    private boolean published = false;

    /** Lower first. Lets the best review lead rather than whichever was typed most recently. */
    @Column(nullable = false, columnDefinition = "integer not null default 0")
    @Builder.Default
    private int sortOrder = 0;

    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
