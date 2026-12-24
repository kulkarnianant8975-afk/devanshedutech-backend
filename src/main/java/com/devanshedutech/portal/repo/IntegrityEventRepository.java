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
}
