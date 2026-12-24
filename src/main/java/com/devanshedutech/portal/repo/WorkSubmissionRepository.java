package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.WorkSubmission;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WorkSubmissionRepository extends JpaRepository<WorkSubmission, String> {
    List<WorkSubmission> findByWorkId(String workId);
    List<WorkSubmission> findByWorkIdIn(Collection<String> workIds);
    List<WorkSubmission> findByUserId(String userId);
    Optional<WorkSubmission> findByWorkIdAndUserId(String workId, String userId);
    long countByWorkId(String workId);
}
