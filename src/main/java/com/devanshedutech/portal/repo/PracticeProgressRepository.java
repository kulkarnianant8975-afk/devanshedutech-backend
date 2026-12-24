package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.PracticeProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PracticeProgressRepository extends JpaRepository<PracticeProgress, String> {
    List<PracticeProgress> findByUserId(String userId);
    List<PracticeProgress> findByUserIdAndTrackId(String userId, String trackId);
    Optional<PracticeProgress> findByUserIdAndTrackIdAndProblemKey(String userId, String trackId, String problemKey);
    List<PracticeProgress> findByUserIdIn(Collection<String> userIds);

    /** Points and problems solved per student, for the practice leaderboard. */
    @Query("select p.userId, sum(p.points), sum(case when p.status = 'SOLVED' then 1 else 0 end), max(p.updatedAt) "
         + "from PracticeProgress p group by p.userId")
    List<Object[]> totals();
}
