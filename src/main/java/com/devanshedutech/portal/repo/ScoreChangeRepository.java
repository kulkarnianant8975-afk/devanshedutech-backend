package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.ScoreChange;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ScoreChangeRepository extends JpaRepository<ScoreChange, String> {

    List<ScoreChange> findByAttemptIdOrderByAtAsc(String attemptId);
}
