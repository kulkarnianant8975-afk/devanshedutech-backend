package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Question;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface QuestionRepository extends JpaRepository<Question, String> {

    List<Question> findByCourseIdOrderByUpdatedAtDesc(String courseId);

    List<Question> findByCourseIdAndCopiedFromId(String courseId, String copiedFromId);
}
