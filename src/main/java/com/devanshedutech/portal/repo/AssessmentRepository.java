package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.Assessment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AssessmentRepository extends JpaRepository<Assessment, String> {

    List<Assessment> findBySeriesIdOrderByOpensAtAscCreatedAtAsc(String seriesId);
    List<Assessment> findByCourseId(String courseId);
    List<Assessment> findByCourseIdIn(Collection<String> courseIds);

    /** Published tests whose results are due and not yet out. */
    @Query("select t from Assessment t where t.resultsReleasedAt is null and t.releaseAt is not null "
         + "and t.releaseAt <= :now and t.status <> 'DRAFT'")
    List<Assessment> findDueForRelease(@Param("now") Instant now);
}
