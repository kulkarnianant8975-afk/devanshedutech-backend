package com.devanshedutech.controller;

import com.devanshedutech.model.Review;
import com.devanshedutech.repository.ReviewRepository;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Student reviews, as the office manages them.
 *
 * <p>Reviews arrive by WhatsApp — a paragraph, sometimes a selfie, occasionally a video — and get
 * typed in here. Nothing reaches the website until somebody publishes it, because the gap between
 * receiving a review and being ready to show it is where the spelling gets checked and the
 * student gets asked whether their face may go on a public page.</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/reviews")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewRepository reviews;

    @Data
    public static class ReviewRequest {
        private String studentName;
        private String courseName;
        private String reviewText;
        private String imageUrl;
        private String videoUrl;
        private Integer rating;
        private Boolean published;
        private Integer sortOrder;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PERM_CONTENT_MANAGE')")
    public List<Review> list() {
        return reviews.findAllByOrderBySortOrderAscCreatedAtDesc();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PERM_CONTENT_MANAGE')")
    public Review create(@RequestBody ReviewRequest request) {
        Review review = Review.builder()
                .studentName(required(request.getStudentName(), "A review needs the student's name."))
                .courseName(blankToNull(request.getCourseName()))
                .reviewText(blankToNull(request.getReviewText()))
                .imageUrl(blankToNull(request.getImageUrl()))
                .videoUrl(blankToNull(request.getVideoUrl()))
                .rating(rating(request.getRating()))
                .published(Boolean.TRUE.equals(request.getPublished()))
                .sortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder())
                .build();

        // A name and nothing else is not a review. Words or a video — one of them has to be here,
        // or the page shows a card with a name on it and no reason for anybody to read it.
        if (review.getReviewText() == null && review.getVideoUrl() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Add what the student said, or a video of them saying it.");
        }

        Review saved = reviews.save(review);
        log.info("Review added for {}", saved.getStudentName());
        return saved;
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('PERM_CONTENT_MANAGE')")
    public Review update(@PathVariable String id, @RequestBody ReviewRequest request) {
        Review review = find(id);

        // Each field is written only when sent, so a form submitting one thing cannot blank the
        // rest — and a publish toggle does not have to resend the whole review.
        if (request.getStudentName() != null) {
            review.setStudentName(required(request.getStudentName(), "A review needs the student's name."));
        }
        if (request.getCourseName() != null) review.setCourseName(blankToNull(request.getCourseName()));
        if (request.getReviewText() != null) review.setReviewText(blankToNull(request.getReviewText()));
        if (request.getImageUrl() != null) review.setImageUrl(blankToNull(request.getImageUrl()));
        if (request.getVideoUrl() != null) review.setVideoUrl(blankToNull(request.getVideoUrl()));
        if (request.getRating() != null) review.setRating(rating(request.getRating()));
        if (request.getPublished() != null) review.setPublished(request.getPublished());
        if (request.getSortOrder() != null) review.setSortOrder(request.getSortOrder());

        if (review.getReviewText() == null && review.getVideoUrl() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A review needs either words or a video. Removing both would leave an empty card.");
        }

        return reviews.save(review);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('PERM_CONTENT_MANAGE')")
    public void delete(@PathVariable String id) {
        Review review = find(id);
        reviews.delete(review);
        log.info("Review for {} deleted", review.getStudentName());
    }

    // ------------------------------------------------------------------

    private Review find(String id) {
        return reviews.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "That review no longer exists."));
    }

    private static String required(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Out of five, or nothing. A six would render as six stars on a five-star scale. */
    private static Integer rating(Integer value) {
        if (value == null) return null;
        if (value < 1 || value > 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A rating runs from 1 to 5.");
        }
        return value;
    }
}
