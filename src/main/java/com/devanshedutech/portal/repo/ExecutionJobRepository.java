package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.ExecutionJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface ExecutionJobRepository extends JpaRepository<ExecutionJob, String> {

    @Query("select j from ExecutionJob j where j.status = 'QUEUED' and j.nextTryAt <= :now order by j.createdAt asc")
    List<ExecutionJob> findDue(@Param("now") Instant now);

    List<ExecutionJob> findByStatus(String status);

    List<ExecutionJob> findByAttemptId(String attemptId);

    long countByStatus(String status);
}
