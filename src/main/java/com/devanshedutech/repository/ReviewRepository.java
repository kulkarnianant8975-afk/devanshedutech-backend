package com.devanshedutech.repository;

import com.devanshedutech.model.Review;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReviewRepository extends JpaRepository<Review, String> {

    /**
     * What the public site shows, in the order somebody chose.
     *
     * <p>Ordered by sortOrder then newest, so the strongest review leads and anything left at the
     * default falls back to recency rather than to whatever the database happens to return.</p>
     */
    List<Review> findByPublishedTrueOrderBySortOrderAscCreatedAtDesc();

    /** Everything, for the admin screen, newest first. */
    List<Review> findAllByOrderBySortOrderAscCreatedAtDesc();
}
