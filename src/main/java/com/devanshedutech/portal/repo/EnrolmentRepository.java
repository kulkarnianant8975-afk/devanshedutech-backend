package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Enrolment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EnrolmentRepository extends JpaRepository<Enrolment, String> {

    List<Enrolment> findByUserId(String userId);
    List<Enrolment> findByCourseId(String courseId);
    Optional<Enrolment> findByUserIdAndCourseId(String userId, String courseId);
}
