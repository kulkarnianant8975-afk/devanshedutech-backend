package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.AttemptAnswer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttemptAnswerRepository extends JpaRepository<AttemptAnswer, String> {

    List<AttemptAnswer> findByAttemptId(String attemptId);
    List<AttemptAnswer> findByAttemptIdIn(Collection<String> attemptIds);
    Optional<AttemptAnswer> findByAttemptIdAndQuestionId(String attemptId, String questionId);
    List<AttemptAnswer> findByGrading(String grading);
}
