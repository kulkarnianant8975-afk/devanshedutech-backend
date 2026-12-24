package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.PracticeSubmission;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PracticeSubmissionRepository extends JpaRepository<PracticeSubmission, String> {
    List<PracticeSubmission> findTop10ByUserIdAndTrackIdAndProblemKeyOrderByCreatedAtDesc(String userId, String trackId, String problemKey);
}
