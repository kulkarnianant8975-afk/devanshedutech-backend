package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.ReviewRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ReviewRequestRepository extends JpaRepository<ReviewRequest, String> {

    List<ReviewRequest> findByAttemptIdOrderByCreatedAtAsc(String attemptId);
    List<ReviewRequest> findByStatusOrderByCreatedAtAsc(String status);
    long countByAttemptIdAndStatus(String attemptId, String status);
}
