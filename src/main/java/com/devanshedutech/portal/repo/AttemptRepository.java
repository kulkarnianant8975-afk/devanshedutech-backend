package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Attempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttemptRepository extends JpaRepository<Attempt, String> {

    List<Attempt> findByTestIdAndUserIdOrderByAttemptNumberAsc(String testId, String userId);
    List<Attempt> findByUserId(String userId);
    List<Attempt> findByTestId(String testId);
    List<Attempt> findByTestIdIn(Collection<String> testIds);
    List<Attempt> findByStatus(String status);
    List<Attempt> findByFlaggedForReviewTrueOrFinalizedBy(String finalizedBy);

    /** Attempts still open after their deadline: the closed-tab case the expiry job exists for. */
    @Query("select a from Attempt a where a.status = 'IN_PROGRESS' and a.deadlineAt < :cutoff")
    List<Attempt> findExpired(@Param("cutoff") Instant cutoff);

    /**
     * Marks the holder of the lease as still there. A bulk update on purpose: it does not bump
     * the row's lock version, so a heartbeat can never make a submission fail.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("update Attempt a set a.leaseSeenAt = :now where a.id = :id and a.leaseId = :lease")
    int touchLease(@Param("id") String id, @Param("lease") String lease, @Param("now") Instant now);

    /** Section timing is written the same way, for the same reason. */
    @org.springframework.data.jpa.repository.Modifying
    @Query("update Attempt a set a.sectionState = :state where a.id = :id")
    int writeSectionState(@Param("id") String id, @Param("state") String state);
}
