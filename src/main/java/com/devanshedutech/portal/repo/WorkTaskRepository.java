package com.devanshedutech.portal.repo;

import com.devanshedutech.portal.model.WorkTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface WorkTaskRepository extends JpaRepository<WorkTask, String> {
    List<WorkTask> findByCourseIdOrderByDueAtDesc(String courseId);
    List<WorkTask> findByCourseIdInAndStatusIn(Collection<String> courseIds, Collection<String> statuses);
}
