package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.IntegrityEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IntegrityEventRepository extends JpaRepository<IntegrityEvent, String> {

    List<IntegrityEvent> findByAttemptIdOrderByServerAtAsc(String attemptId);
    Optional<IntegrityEvent> findFirstByAttemptIdAndCategoryOrderByLastAtDesc(String attemptId, String category);

    /** Retention: events are evidence for a review, not a permanent record of a student. */
    @org.springframework.data.jpa.repository.Modifying
    @Query("delete from IntegrityEvent e where e.serverAt < :before")
    int deleteOlderThan(@Param("before") Instant before);
}
